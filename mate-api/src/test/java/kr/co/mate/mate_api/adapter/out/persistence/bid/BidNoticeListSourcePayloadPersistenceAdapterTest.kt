package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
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
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("local")
@Transactional
@Import(TestcontainersConfiguration::class)
class BidNoticeListSourcePayloadPersistenceAdapterTest {
    @Autowired
    private lateinit var repository: BidNoticeListSourcePayloadPort

    @Autowired
    private lateinit var processingJobPort: NaraSourcePayloadProcessingJobPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val jsonMapper = JsonMapper.builder().build()

    @Nested
    @DisplayName("멱등 저장")
    inner class IdempotentInsert {
        @DisplayName("신규 requestKey는 JSONB와 주요 스칼라 값을 저장하고 신규 결과를 반환한다")
        @Test
        fun insertIfAbsent_newRequest_insertsPayloadAndReturnsNewResult() {
            val requestKey = "$REQUEST_KEY_PREFIX:new"
            val result =
                repository.insertIfAbsent(
                    createCommand(requestKey = requestKey, collectionMode = SourceCollectionMode.BACKFILL),
                )
            val row = findPayloadRow(result.id)

            assertThat(result.requestKey).isEqualTo(requestKey)
            assertThat(result.duplicate).isFalse()
            assertThat(row.source).isEqualTo("NARA")
            assertThat(row.operation).isEqualTo(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK)
            assertThat(row.collectionMode).isEqualTo(SourceCollectionMode.BACKFILL)
            assertThat(row.requestKey).isEqualTo(requestKey)
            assertThat(row.requestParams["filters"]["region"].stringValue()).isEqualTo("서울")
            assertThat(row.payloadJson["response"]["body"]["items"]["item"]).hasSize(2)
            assertThat(row.fetchedAtSeoul).isEqualTo(LocalDateTime.of(2026, 6, 18, 3, 0))
            assertThat(row.itemCount).isEqualTo(2)
            assertThat(row.createdAt).isNotNull()
            assertThat(row.updatedAt).isNotNull()
        }

        @DisplayName("동일 requestKey는 unique 예외 없이 duplicate 결과를 반환하고 최초 payload를 유지한다")
        @Test
        fun insertIfAbsent_duplicateRequest_returnsDuplicateAndPreservesOriginalPayload() {
            val requestKey = "$REQUEST_KEY_PREFIX:duplicate"
            val first =
                repository.insertIfAbsent(
                    createCommand(requestKey = requestKey, payloadJson = payloadWithItems("202606180001", "202606180002")),
                )

            val duplicate =
                repository.insertIfAbsent(
                    createCommand(
                        requestKey = requestKey,
                        payloadJson = payloadWithItems("CHANGED"),
                        itemCount = 1,
                        fetchedAt = OffsetDateTime.parse("2026-06-18T04:00:00+09:00"),
                    ),
                )
            val row = findPayloadRow(first.id)

            assertThat(duplicate.id).isEqualTo(first.id)
            assertThat(duplicate.duplicate).isTrue()
            assertThat(row.itemCount).isEqualTo(2)
            assertThat(row.payloadJson["response"]["body"]["items"]["item"][0]["bidNtceNo"].stringValue())
                .isEqualTo("202606180001")
            assertThat(countRowsByRequestKey(requestKey)).isOne()
        }

        @DisplayName("soft-delete된 requestKey도 복구하지 않고 duplicate 결과로 처리한다")
        @Test
        fun insertIfAbsent_softDeletedRequestKey_returnsDuplicateWithoutRestoring() {
            val requestKey = "$REQUEST_KEY_PREFIX:soft-deleted"
            val first =
                repository.insertIfAbsent(
                    createCommand(requestKey = requestKey),
                )
            jdbcTemplate.update(
                "UPDATE bid_notice_source_payloads SET deleted_at = ? WHERE id = ?",
                OffsetDateTime.parse("2026-06-18T04:00:00+09:00"),
                first.id,
            )

            val duplicate =
                repository.insertIfAbsent(
                    createCommand(
                        requestKey = requestKey,
                        payloadJson = payloadWithItems("CHANGED"),
                        itemCount = 1,
                        fetchedAt = OffsetDateTime.parse("2026-06-18T05:00:00+09:00"),
                    ),
                )

            assertThat(duplicate.id).isEqualTo(first.id)
            assertThat(duplicate.duplicate).isTrue()
            assertThat(countRowsByRequestKey(requestKey)).isOne()
            assertThat(countActiveRowsByRequestKey(requestKey)).isZero()
            assertThat(findDeletedAt(first.id)).isNotNull()
        }
    }

    @Nested
    @DisplayName("DB 스키마 계약")
    inner class SchemaContract {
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
                    "idx_bn_source_payloads_fetched_at",
                )
        }

        @DisplayName("item_count 음수 raw insert는 DB check constraint로 거부된다")
        @Test
        fun insert_negativeItemCount_throwsDataIntegrityViolationException() {
            val requestKey = "$REQUEST_KEY_PREFIX:negative-item-count"
            val processingJobId = insertProcessingJob(requestKey)
            assertThatThrownBy {
                jdbcTemplate.update(
                    """
                    INSERT INTO bid_notice_source_payloads (
                        processing_job_id,
                        source,
                        operation,
                        collection_mode,
                        request_key,
                        request_params,
                        payload_json,
                        fetched_at,
                        item_count
                    ) VALUES (
                        ?,
                        ?,
                        ?,
                        ?,
                        ?,
                        CAST(? AS jsonb),
                        CAST(? AS jsonb),
                        CURRENT_TIMESTAMP,
                        ?
                    )
                    """.trimIndent(),
                    processingJobId,
                    "NARA",
                    NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK.name,
                    SourceCollectionMode.INCREMENTAL.name,
                    requestKey,
                    """{"pageNo":1}""",
                    """{"response":{"body":{"items":{"item":[]}}}}""",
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
                              'item_count',
                              'processing_job_id'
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
            assertThat(columns["item_count"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["processing_job_id"]?.get("is_nullable")).isEqualTo("NO")
        }
    }

    private fun createCommand(
        requestKey: String,
        collectionMode: SourceCollectionMode = SourceCollectionMode.INCREMENTAL,
        payloadJson: JsonNode = payloadWithItems("202606180001", "202606180002"),
        itemCount: Int = 2,
        fetchedAt: OffsetDateTime = OffsetDateTime.parse("2026-06-18T03:00:00+09:00"),
    ): BidNoticeListSourcePayloadInsertCommand {
        val savedAt = OffsetDateTime.parse("2026-06-18T03:00:00+09:00")
        val processingJobId =
            processingJobPort
                .insertIfAbsent(
                    NaraSourcePayloadJobInsertCommand(
                        payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
                        requestKey = requestKey,
                        collectionRunId = null,
                        collectionOperation = null,
                        queryType = NaraBidNoticeQueryType.REGISTERED_AT,
                        pageNo = 1,
                        itemCount = itemCount,
                        savedAt = savedAt,
                        businessType = BidType.CONSTRUCTION,
                    ),
                ).jobId
        return BidNoticeListSourcePayloadInsertCommand(
            processingJobId = processingJobId,
            source = "NARA",
            operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            collectionMode = collectionMode,
            requestKey = requestKey,
            requestParams =
                jsonMapper.readTree(
                    """{"pageNo":1,"numOfRows":100,"filters":{"region":"서울"}}""",
                ),
            payloadJson = payloadJson,
            fetchedAt = fetchedAt,
            itemCount = itemCount,
            savedAt = savedAt,
        )
    }

    private fun insertProcessingJob(requestKey: String): Long =
        processingJobPort
            .insertIfAbsent(
                NaraSourcePayloadJobInsertCommand(
                    payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
                    requestKey = requestKey,
                    collectionRunId = null,
                    collectionOperation = null,
                    queryType = NaraBidNoticeQueryType.REGISTERED_AT,
                    pageNo = 1,
                    itemCount = 0,
                    savedAt = OffsetDateTime.parse("2026-06-18T03:00:00+09:00"),
                    businessType = BidType.CONSTRUCTION,
                ),
            ).jobId

    private fun payloadWithItems(vararg bidNoticeNumbers: String): JsonNode {
        val items = bidNoticeNumbers.joinToString(",") { """{"bidNtceNo":"$it"}""" }
        return jsonMapper.readTree("""{"response":{"body":{"items":{"item":[$items]}}}}""")
    }

    private fun findPayloadRow(id: Long): SourcePayloadRow =
        jdbcTemplate.queryForObject(
            """
            SELECT
                id,
                source,
                operation,
                collection_mode,
                request_key,
                request_params::text AS request_params,
                payload_json::text AS payload_json,
                fetched_at AT TIME ZONE 'Asia/Seoul' AS fetched_at_seoul,
                item_count,
                created_at,
                updated_at
            FROM bid_notice_source_payloads
            WHERE id = ?
            """.trimIndent(),
            { rs, _ ->
                SourcePayloadRow(
                    id = rs.getLong("id"),
                    source = rs.getString("source"),
                    operation = NaraSourceOperation.valueOf(rs.getString("operation")),
                    collectionMode = SourceCollectionMode.valueOf(rs.getString("collection_mode")),
                    requestKey = rs.getString("request_key"),
                    requestParams = jsonMapper.readTree(rs.getString("request_params")),
                    payloadJson = jsonMapper.readTree(rs.getString("payload_json")),
                    fetchedAtSeoul = rs.getTimestamp("fetched_at_seoul").toLocalDateTime(),
                    itemCount = rs.getInt("item_count"),
                    createdAt = rs.getTimestamp("created_at").toInstant(),
                    updatedAt = rs.getTimestamp("updated_at").toInstant(),
                )
            },
            id,
        ) ?: error("source payload row를 찾을 수 없습니다. id=$id")

    private fun countRowsByRequestKey(requestKey: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bid_notice_source_payloads WHERE request_key = ?",
            Int::class.java,
            requestKey,
        ) ?: 0

    private fun countActiveRowsByRequestKey(requestKey: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bid_notice_source_payloads WHERE request_key = ? AND deleted_at IS NULL",
            Int::class.java,
            requestKey,
        ) ?: 0

    private fun findDeletedAt(id: Long): OffsetDateTime? =
        jdbcTemplate.queryForObject(
            "SELECT deleted_at FROM bid_notice_source_payloads WHERE id = ?",
            OffsetDateTime::class.java,
            id,
        )

    companion object {
        private const val REQUEST_KEY_PREFIX = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260618:jooq"
    }

    private data class SourcePayloadRow(
        val id: Long,
        val source: String,
        val operation: NaraSourceOperation,
        val collectionMode: SourceCollectionMode,
        val requestKey: String,
        val requestParams: JsonNode,
        val payloadJson: JsonNode,
        val fetchedAtSeoul: LocalDateTime,
        val itemCount: Int,
        val createdAt: java.time.Instant,
        val updatedAt: java.time.Instant,
    )
}
