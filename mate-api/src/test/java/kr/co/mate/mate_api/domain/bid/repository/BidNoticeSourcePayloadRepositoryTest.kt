package kr.co.mate.mate_api.domain.bid.repository

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.persistence.EntityManager
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeSourcePayload
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

@SpringBootTest
@ActiveProfiles("local")
@Transactional
@Import(TestcontainersConfiguration::class)
@TestPropertySource(properties = ["spring.jpa.hibernate.ddl-auto=none"])
class BidNoticeSourcePayloadRepositoryTest {
    @Autowired
    private lateinit var repository: BidNoticeSourcePayloadRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var entityManager: EntityManager

    @Nested
    @DisplayName("JSONB 저장/조회")
    inner class JsonbPersistence {
        @DisplayName("nested requestParams와 payloadJson을 저장하고 같은 구조로 조회한다")
        @Test
        fun save_nestedJsonNodes_preservesJsonStructure() {
            val saved = repository.saveAndFlush(createPayload())
            entityManager.clear()

            val found = repository.findById(saved.id!!).orElseThrow()

            assertThat(found.requestParams["pageNo"].asInt()).isEqualTo(1)
            assertThat(found.requestParams["filters"]["region"].asText()).isEqualTo("서울")
            assertThat(found.payloadJson["response"]["header"]["resultCode"].asText()).isEqualTo("00")
            assertThat(found.payloadJson["response"]["body"]["items"]["item"][0]["bidNtceNo"].asText())
                .isEqualTo("202605190001")
        }

        @DisplayName("저장 후 조회하면 enum, fetchedAt, itemCount가 유지된다")
        @Test
        fun save_sourcePayload_preservesScalarFields() {
            val saved =
                repository.saveAndFlush(
                    createPayload(
                        requestKey = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260519:page=2",
                        itemCount = 25,
                    ),
                )
            entityManager.clear()

            val found = repository.findById(saved.id!!).orElseThrow()

            assertThat(found.operation).isEqualTo(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK)
            assertThat(found.collectionMode).isEqualTo(SourceCollectionMode.INCREMENTAL)
            assertThat(found.status).isEqualTo(SourcePayloadStatus.RECEIVED)
            assertThat(found.fetchedAt).isEqualTo(LocalDateTime.of(2026, 5, 19, 2, 30))
            assertThat(found.itemCount).isEqualTo(25)
        }

        @DisplayName("BACKFILL collectionMode를 저장 후 조회하면 값이 유지된다")
        @Test
        fun save_backfillCollectionMode_preservesCollectionMode() {
            val saved =
                repository.saveAndFlush(
                    createPayload(
                        requestKey = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260519:backfill",
                        collectionMode = SourceCollectionMode.BACKFILL,
                    ),
                )
            entityManager.clear()

            val found = repository.findById(saved.id!!).orElseThrow()

            assertThat(found.collectionMode).isEqualTo(SourceCollectionMode.BACKFILL)
        }
    }

    @Nested
    @DisplayName("DB 매핑")
    inner class DatabaseMapping {
        @DisplayName("operation과 status는 enum 이름 문자열로 저장된다")
        @Test
        fun save_enumFields_storesEnumNames() {
            repository.saveAndFlush(createPayload())

            val row =
                jdbcTemplate.queryForMap(
                    "SELECT operation, collection_mode, status FROM bid_notice_source_payloads WHERE request_key = ?",
                    REQUEST_KEY,
                )

            assertThat(row["operation"]).isEqualTo("GET_BID_PBLANC_LIST_INFO_CNSTWK")
            assertThat(row["collection_mode"]).isEqualTo("INCREMENTAL")
            assertThat(row["status"]).isEqualTo("RECEIVED")
        }

        @DisplayName("BACKFILL collectionMode는 enum 이름 문자열로 저장된다")
        @Test
        fun save_backfillCollectionMode_storesEnumName() {
            val requestKey = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260519:backfill-raw"
            repository.saveAndFlush(
                createPayload(
                    requestKey = requestKey,
                    collectionMode = SourceCollectionMode.BACKFILL,
                ),
            )

            val collectionMode =
                jdbcTemplate.queryForObject(
                    "SELECT collection_mode FROM bid_notice_source_payloads WHERE request_key = ?",
                    String::class.java,
                    requestKey,
                )

            assertThat(collectionMode).isEqualTo("BACKFILL")
        }

        @DisplayName("request_params와 payload_json 컬럼은 PostgreSQL jsonb 타입이다")
        @Test
        fun migration_jsonColumns_areJsonbType() {
            val columns =
                jdbcTemplate.queryForList(
                    """
                    SELECT column_name, udt_name
                    FROM information_schema.columns
                    WHERE table_name = 'bid_notice_source_payloads'
                      AND column_name IN ('request_params', 'payload_json')
                    """.trimIndent(),
                )
            val columnTypes = columns.associate { it["column_name"] to it["udt_name"] }

            assertThat(columnTypes)
                .containsEntry("request_params", "jsonb")
                .containsEntry("payload_json", "jsonb")
        }

        @DisplayName("request_key unique constraint와 주요 조회 index가 존재한다")
        @Test
        fun migration_constraintsAndIndexes_exist() {
            val uniqueConstraintCount =
                jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM information_schema.table_constraints
                    WHERE table_name = 'bid_notice_source_payloads'
                      AND constraint_name = 'uq_bid_notice_source_payload_request_key'
                      AND constraint_type = 'UNIQUE'
                    """.trimIndent(),
                    Int::class.java,
                )
            val checkConstraintCount =
                jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM information_schema.table_constraints
                    WHERE table_name = 'bid_notice_source_payloads'
                      AND constraint_name = 'chk_bid_notice_source_payload_item_count_non_negative'
                      AND constraint_type = 'CHECK'
                    """.trimIndent(),
                    Int::class.java,
                )
            val indexNames =
                jdbcTemplate.queryForList(
                    """
                    SELECT indexname
                    FROM pg_indexes
                    WHERE tablename = 'bid_notice_source_payloads'
                    """.trimIndent(),
                    String::class.java,
                )

            assertThat(uniqueConstraintCount).isOne()
            assertThat(checkConstraintCount).isOne()
            assertThat(indexNames)
                .contains(
                    "idx_bn_source_payloads_operation",
                    "idx_bn_source_payloads_status",
                    "idx_bn_source_payloads_fetched_at",
                )
        }
    }

    @Nested
    @DisplayName("requestKey 조회")
    inner class RequestKeyLookup {
        @DisplayName("findByRequestKey는 존재하는 requestKey의 payload를 반환한다")
        @Test
        fun findByRequestKey_existingKey_returnsPayload() {
            repository.saveAndFlush(createPayload())
            entityManager.clear()

            val found = repository.findByRequestKey(REQUEST_KEY)

            assertThat(found).isNotNull
            assertThat(found?.requestKey).isEqualTo(REQUEST_KEY)
        }

        @DisplayName("findByRequestKey는 없는 requestKey에 null을 반환한다")
        @Test
        fun findByRequestKey_missingKey_returnsNull() {
            val found = repository.findByRequestKey("missing-request-key")

            assertThat(found).isNull()
        }

        @DisplayName("existsByRequestKey는 존재 여부를 true/false로 반환한다")
        @Test
        fun existsByRequestKey_existingAndMissingKey_returnsBoolean() {
            repository.saveAndFlush(createPayload())

            assertThat(repository.existsByRequestKey(REQUEST_KEY)).isTrue()
            assertThat(repository.existsByRequestKey("missing-request-key")).isFalse()
        }

        @DisplayName("softDelete된 payload는 findByRequestKey와 existsByRequestKey에서 제외된다")
        @Test
        fun requestKeyLookup_softDeletedPayload_excludesDeletedRow() {
            val saved = repository.saveAndFlush(createPayload())
            saved.softDelete(FIXED_CLOCK)
            repository.saveAndFlush(saved)
            entityManager.clear()

            assertThat(repository.findByRequestKey(REQUEST_KEY)).isNull()
            assertThat(repository.existsByRequestKey(REQUEST_KEY)).isFalse()
        }
    }

    @Nested
    @DisplayName("DB 제약")
    inner class Constraints {
        @DisplayName("같은 requestKey를 두 번 저장하면 unique constraint 위반이 발생한다")
        @Test
        fun save_duplicateRequestKey_throwsDataIntegrityViolationException() {
            repository.saveAndFlush(createPayload())

            assertThatThrownBy {
                repository.saveAndFlush(
                    createPayload(
                        source = "NARA",
                        requestKey = REQUEST_KEY,
                        itemCount = 99,
                    ),
                )
            }.isInstanceOf(DataIntegrityViolationException::class.java)
        }

        @DisplayName("item_count 음수 raw insert는 DB check constraint로 거부된다")
        @Test
        fun insert_negativeItemCount_throwsDataIntegrityViolationException() {
            assertThatThrownBy {
                jdbcTemplate.update(
                    """
                    INSERT INTO bid_notice_source_payloads (
                        source,
                        operation,
                        collection_mode,
                        request_key,
                        request_params,
                        payload_json,
                        fetched_at,
                        status,
                        item_count
                    ) VALUES (
                        ?,
                        ?,
                        ?,
                        ?,
                        CAST(? AS jsonb),
                        CAST(? AS jsonb),
                        CURRENT_TIMESTAMP,
                        ?,
                        ?
                    )
                    """.trimIndent(),
                    "NARA",
                    NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK.name,
                    SourceCollectionMode.INCREMENTAL.name,
                    "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260519:negative-item-count",
                    """{"pageNo":1}""",
                    """{"response":{"body":{"items":{"item":[]}}}}""",
                    SourcePayloadStatus.RECEIVED.name,
                    -1,
                )
            }.isInstanceOf(DataIntegrityViolationException::class.java)
        }

        @DisplayName("주요 컬럼의 NOT NULL과 문자열 길이 제약이 존재한다")
        @Test
        fun migration_requiredColumns_haveNullabilityAndLengthConstraints() {
            val columns =
                jdbcTemplate
                    .queryForList(
                        """
                        SELECT column_name, is_nullable, character_maximum_length
                        FROM information_schema.columns
                        WHERE table_name = 'bid_notice_source_payloads'
                          AND column_name IN (
                              'source',
                              'operation',
                              'collection_mode',
                              'request_key',
                              'request_params',
                              'payload_json',
                              'fetched_at',
                              'status',
                              'item_count',
                              'error_message'
                          )
                        """.trimIndent(),
                    ).associateBy { it["column_name"] as String }

            assertThat(columns["source"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["source"]?.get("character_maximum_length")).isEqualTo(30)
            assertThat(columns["operation"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["operation"]?.get("character_maximum_length")).isEqualTo(100)
            assertThat(columns["collection_mode"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["collection_mode"]?.get("character_maximum_length")).isEqualTo(30)
            assertThat(columns["request_key"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["request_key"]?.get("character_maximum_length")).isEqualTo(200)
            assertThat(columns["request_params"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["payload_json"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["fetched_at"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["status"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["status"]?.get("character_maximum_length")).isEqualTo(30)
            assertThat(columns["item_count"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["error_message"]?.get("character_maximum_length")).isEqualTo(1000)
        }
    }

    @Nested
    @DisplayName("BaseEntity 연동")
    inner class BaseEntityIntegration {
        @DisplayName("저장된 payload에는 createdAt과 updatedAt이 설정된다")
        @Test
        fun save_sourcePayload_setsAuditFields() {
            val saved = repository.saveAndFlush(createPayload())
            entityManager.clear()

            val found = repository.findById(saved.id!!).orElseThrow()

            assertThat(found.createdAt).isNotNull()
            assertThat(found.updatedAt).isNotNull()
        }

        @DisplayName("softDelete된 payload는 일반 조회에서 제외된다")
        @Test
        fun findAll_softDeletedPayload_excludesDeletedRow() {
            val saved = repository.saveAndFlush(createPayload())
            saved.softDelete(FIXED_CLOCK)
            repository.saveAndFlush(saved)
            entityManager.clear()

            val allPayloads = repository.findAll()
            val rawDeletedAt =
                jdbcTemplate.queryForObject(
                    "SELECT deleted_at IS NOT NULL FROM bid_notice_source_payloads WHERE id = ?",
                    Boolean::class.java,
                    saved.id,
                )

            assertThat(allPayloads).isEmpty()
            assertThat(rawDeletedAt).isTrue()
        }
    }

    @Nested
    @DisplayName("상태 변경 저장")
    inner class StatusPersistence {
        @DisplayName("markProcessed 후 저장하고 재조회하면 처리 상태와 시간이 유지된다")
        @Test
        fun save_processedPayload_persistsProcessedStateAndTime() {
            val payload = createPayload()
            payload.markProcessed(FIXED_CLOCK)

            val saved = repository.saveAndFlush(payload)
            entityManager.clear()

            val found = repository.findById(saved.id!!).orElseThrow()
            assertThat(found.status).isEqualTo(SourcePayloadStatus.PROCESSED)
            assertThat(found.processedAt).isEqualTo(LocalDateTime.of(2026, 5, 19, 4, 0))
            assertThat(found.errorMessage).isNull()
        }

        @DisplayName("markFailed 후 저장하고 재조회하면 실패 상태와 1000자 오류 메시지가 유지된다")
        @Test
        fun save_failedPayload_persistsFailedStateAndTruncatedMessage() {
            val payload = createPayload()
            val message = "실".repeat(ERROR_MESSAGE_MAX_LENGTH + 1)
            payload.markFailed(message)

            val saved = repository.saveAndFlush(payload)
            entityManager.clear()

            val found = repository.findById(saved.id!!).orElseThrow()
            assertThat(found.status).isEqualTo(SourcePayloadStatus.FAILED)
            assertThat(found.errorMessage).hasSize(ERROR_MESSAGE_MAX_LENGTH)
            assertThat(found.errorMessage).isEqualTo("실".repeat(ERROR_MESSAGE_MAX_LENGTH))
            assertThat(found.processedAt).isNull()
        }
    }

    private fun createPayload(
        source: String = "NARA",
        requestKey: String = REQUEST_KEY,
        itemCount: Int = 3,
        collectionMode: SourceCollectionMode = SourceCollectionMode.INCREMENTAL,
    ): BidNoticeSourcePayload =
        BidNoticeSourcePayload(
            source = source,
            operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            collectionMode = collectionMode,
            requestKey = requestKey,
            requestParams = requestParams,
            payloadJson = payloadJson,
            fetchedAt = LocalDateTime.of(2026, 5, 19, 2, 30),
            itemCount = itemCount,
        )

    companion object {
        private const val ERROR_MESSAGE_MAX_LENGTH = 1000
        private const val REQUEST_KEY = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260519:page=1"
        private val ZONE_SEOUL = ZoneId.of("Asia/Seoul")
        private val FIXED_CLOCK =
            Clock.fixed(
                LocalDate.of(2026, 5, 19).atTime(4, 0).toInstant(ZoneOffset.ofHours(9)),
                ZONE_SEOUL,
            )
        private val objectMapper = ObjectMapper()
        private val requestParams: JsonNode =
            objectMapper.readTree(
                """
                {
                  "inqryDiv": "1",
                  "pageNo": 1,
                  "numOfRows": 100,
                  "filters": {
                    "region": "서울",
                    "constructionType": "공사"
                  }
                }
                """.trimIndent(),
            )
        private val payloadJson: JsonNode =
            objectMapper.readTree(
                """
                {
                  "response": {
                    "header": {
                      "resultCode": "00",
                      "resultMsg": "NORMAL SERVICE"
                    },
                    "body": {
                      "items": {
                        "item": [
                          {
                            "bidNtceNo": "202605190001",
                            "bidNtceOrd": "00",
                            "bidNtceNm": "테스트 공고"
                          }
                        ]
                      }
                    }
                  }
                }
                """.trimIndent(),
            )
    }
}
