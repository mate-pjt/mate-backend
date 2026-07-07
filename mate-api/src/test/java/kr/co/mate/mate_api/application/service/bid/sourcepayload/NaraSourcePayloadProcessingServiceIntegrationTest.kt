package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessingUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, SourcePayloadProcessingFixedClockConfiguration::class)
class NaraSourcePayloadProcessingServiceIntegrationTest {
    @Autowired
    private lateinit var processingUseCase: SourcePayloadProcessingUseCase

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_run_notices RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payload_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_run_operations RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("정상 page는 공고를 저장하고 source payload를 PROCESSED로 완료한다")
    fun process_allValidItems_completesProcessed() {
        val sourcePayloadId =
            insertSourcePayload(
                payloadJson =
                    successPayload(
                        validItem("20260623-001", "00", "첫 번째 공고"),
                        validItem("20260623-002", "00", "두 번째 공고"),
                    ),
                itemCount = 2,
            )

        val result = processingUseCase.process(sourcePayloadId)

        val row = findSourcePayload(sourcePayloadId)
        assertThat(result.processed).isTrue()
        assertThat(result.status).isEqualTo(SourcePayloadStatus.PROCESSED)
        assertThat(result.succeededItemCount).isEqualTo(2)
        assertThat(result.failedItemCount).isZero()
        assertThat(row["status"]).isEqualTo(SourcePayloadStatus.PROCESSED.name)
        assertThat(row["succeeded_item_count"]).isEqualTo(2)
        assertThat(row["failed_item_count"]).isEqualTo(0)
        assertThat(row["processed_at"]).isNotNull()
        assertThat(countRows("bid_notices")).isEqualTo(2)
        assertThat(countRows("bid_notice_source_payload_failures")).isZero()
    }

    @Test
    @DisplayName("수집 실행 공고 목록 payload를 처리하면 run 기준 공고 목록을 기록한다")
    fun process_collectionRunBidNoticeList_recordsRunNotices() {
        val collectionRunId = insertCollectionRun()
        val sourcePayloadId =
            insertSourcePayload(
                payloadJson =
                    successPayload(
                        validItem("20260707-001", "00", "첫 번째 공고"),
                        validItem("20260707-002", "00", "두 번째 공고"),
                    ),
                itemCount = 2,
                collectionRunId = collectionRunId,
                collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            )

        val result = processingUseCase.process(sourcePayloadId)

        assertThat(result.status).isEqualTo(SourcePayloadStatus.PROCESSED)
        assertThat(countRows("bid_notices")).isEqualTo(2)
        assertThat(countRows("nara_collection_run_notices")).isEqualTo(2)
        assertThat(storedRunNoticeKeys(collectionRunId))
            .containsExactlyInAnyOrder("20260707-001:00", "20260707-002:00")
    }

    @Test
    @DisplayName("일부 item 오류는 정상 공고와 실패 기록을 함께 저장하고 PROCESSED_WITH_ERRORS로 완료한다")
    fun process_itemFailure_completesProcessedWithErrors() {
        val sourcePayloadId =
            insertSourcePayload(
                payloadJson =
                    successPayload(
                        validItem("20260623-003", "00", "정상 공고"),
                        """{"bidNtceNo":"20260623-004","bidNtceNm":"차수 누락 공고"}""",
                    ),
                itemCount = 2,
            )

        val result = processingUseCase.process(sourcePayloadId)

        val row = findSourcePayload(sourcePayloadId)
        val failure =
            jdbcTemplate.queryForMap(
                "SELECT * FROM bid_notice_source_payload_failures WHERE source_payload_id = ?",
                sourcePayloadId,
            )
        assertThat(result.status).isEqualTo(SourcePayloadStatus.PROCESSED_WITH_ERRORS)
        assertThat(result.succeededItemCount).isEqualTo(1)
        assertThat(result.failedItemCount).isEqualTo(1)
        assertThat(row["status"]).isEqualTo(SourcePayloadStatus.PROCESSED_WITH_ERRORS.name)
        assertThat(row["succeeded_item_count"]).isEqualTo(1)
        assertThat(row["failed_item_count"]).isEqualTo(1)
        assertThat(countRows("bid_notices")).isEqualTo(1)
        assertThat(failure["item_index"]).isEqualTo(1)
        assertThat(failure["error_code"]).isEqualTo("MISSING_BID_NOTICE_ORDER")
    }

    @Test
    @DisplayName("batch 오류는 공고를 저장하지 않고 source payload를 FAILED로 완료한다")
    fun process_batchFailure_marksFailed() {
        val sourcePayloadId =
            insertSourcePayload(
                payloadJson =
                    """
                    {
                      "response": {
                        "header": {
                          "resultCode": "99",
                          "resultMsg": "ERROR"
                        },
                        "body": {
                          "items": {
                            "item": []
                          }
                        }
                      }
                    }
                    """.trimIndent(),
                itemCount = 0,
            )

        val result = processingUseCase.process(sourcePayloadId)

        val row = findSourcePayload(sourcePayloadId)
        assertThat(result.status).isEqualTo(SourcePayloadStatus.FAILED)
        assertThat(row["status"]).isEqualTo(SourcePayloadStatus.FAILED.name)
        assertThat(row["error_message"].toString()).contains("NARA_RESULT_ERROR")
        assertThat(row["processed_at"]).isNotNull()
        assertThat(countRows("bid_notices")).isZero()
    }

    @Test
    @DisplayName("완료 transaction 중 공고 upsert가 실패하면 공고 저장은 rollback되고 source payload는 RETRY_WAIT가 된다")
    fun process_upsertFailure_rollsBackPageWriteAndMarksRetryWait() {
        val sourcePayloadId =
            insertSourcePayload(
                payloadJson =
                    successPayload(
                        validItem("20260623-005", "00", "정상 공고"),
                        validItem("20260623-006", "00", "가".repeat(501)),
                    ),
                itemCount = 2,
            )

        val result = processingUseCase.process(sourcePayloadId)

        val row = findSourcePayload(sourcePayloadId)
        assertThat(result.status).isEqualTo(SourcePayloadStatus.RETRY_WAIT)
        assertThat(row["status"]).isEqualTo(SourcePayloadStatus.RETRY_WAIT.name)
        assertThat(row["processing_attempt_count"]).isEqualTo(1)
        assertThat(row["next_retry_at"].toInstant()).isEqualTo(FIXED_INSTANT.plusSeconds(60))
        assertThat(row["error_message"].toString()).contains("DataIntegrityViolationException")
        assertThat(countRows("bid_notices")).isZero()
        assertThat(countRows("bid_notice_source_payload_failures")).isZero()
    }

    @Test
    @DisplayName("마지막 처리 시도에서 공고 upsert가 실패하면 source payload를 FAILED로 완료한다")
    fun process_upsertFailureOnLastAttempt_marksFailed() {
        val sourcePayloadId =
            insertSourcePayload(
                payloadJson =
                    successPayload(
                        validItem("20260623-007", "00", "정상 공고"),
                        validItem("20260623-008", "00", "나".repeat(501)),
                    ),
                itemCount = 2,
                processingAttemptCount = 2,
            )

        val result = processingUseCase.process(sourcePayloadId)

        val row = findSourcePayload(sourcePayloadId)
        assertThat(result.status).isEqualTo(SourcePayloadStatus.FAILED)
        assertThat(row["status"]).isEqualTo(SourcePayloadStatus.FAILED.name)
        assertThat(row["processing_attempt_count"]).isEqualTo(3)
        assertThat(row["next_retry_at"]).isNull()
        assertThat(row["error_message"].toString()).contains("DataIntegrityViolationException")
        assertThat(row["processed_at"]).isNotNull()
        assertThat(countRows("bid_notices")).isZero()
        assertThat(countRows("bid_notice_source_payload_failures")).isZero()
    }

    private fun insertSourcePayload(
        payloadJson: String,
        itemCount: Int,
        processingAttemptCount: Int = 0,
        collectionRunId: Long? = null,
        collectionOperation: NaraCollectionRunOperation? = null,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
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
                    item_count,
                    processing_attempt_count,
                    collection_run_id,
                    collection_operation
                ) VALUES (
                    ?,
                    ?,
                    ?,
                    ?,
                    CAST(? AS jsonb),
                    CAST(? AS jsonb),
                    ?,
                    ?,
                    ?,
                    ?,
                    ?,
                    ?
                )
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "NARA",
                NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK.name,
                SourceCollectionMode.INCREMENTAL.name,
                "request-key-$itemCount-${System.nanoTime()}",
                """{"pageNo":1}""",
                payloadJson,
                OffsetDateTime.parse("2026-06-23T09:00:00+09:00"),
                SourcePayloadStatus.RECEIVED.name,
                itemCount,
                processingAttemptCount,
                collectionRunId,
                collectionOperation?.name,
            ),
        )

    private fun insertCollectionRun(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs (
                    collection_run_key,
                    collection_mode,
                    window_start,
                    window_end,
                    status,
                    started_at
                ) VALUES (
                    ?,
                    'INCREMENTAL',
                    ?,
                    ?,
                    'RUNNING',
                    ?
                )
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "nara-20260707-1000-1029-incremental",
                OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
                OffsetDateTime.parse("2026-07-07T10:29:59+09:00"),
                OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
            ),
        )

    private fun successPayload(vararg items: String): String =
        """
        {
          "response": {
            "header": {
              "resultCode": "00",
              "resultMsg": "NORMAL"
            },
            "body": {
              "items": {
                "item": [
                  ${items.joinToString(",\n")}
                ]
              }
            }
          }
        }
        """.trimIndent()

    private fun validItem(
        bidNtceNo: String,
        bidNtceOrd: String,
        noticeName: String,
    ): String =
        """
        {
          "bidNtceNo": "$bidNtceNo",
          "bidNtceOrd": "$bidNtceOrd",
          "bidNtceNm": "$noticeName",
          "bidMethdNm": "전자입찰",
          "bidBeginDt": "2026-06-23 09:00:00",
          "bidClseDt": "2026-06-24 18:00:00",
          "opengDt": "2026-06-25 10:30:00",
          "ntceInsttNm": "공고기관",
          "dminsttNm": "수요기관",
          "asignBdgtAmt": "1000",
          "presmptPrce": "900"
        }
        """.trimIndent()

    private fun findSourcePayload(sourcePayloadId: Long): Map<String, Any?> =
        jdbcTemplate.queryForMap("SELECT * FROM bid_notice_source_payloads WHERE id = ?", sourcePayloadId)

    private fun countRows(tableName: String): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Int::class.java) ?: 0

    private fun storedRunNoticeKeys(collectionRunId: Long): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT bid_ntce_no || ':' || bid_ntce_ord
            FROM nara_collection_run_notices
            WHERE collection_run_id = ?
            ORDER BY id
            """.trimIndent(),
            String::class.java,
            collectionRunId,
        )

    private fun Any?.toInstant(): Instant =
        when (this) {
            is OffsetDateTime -> toInstant()
            is Timestamp -> toInstant()
            else -> error("지원하지 않는 timestamp 값입니다. value=$this")
        }

    companion object {
        private val FIXED_INSTANT: Instant = Instant.parse("2026-06-23T00:00:00Z")
    }
}

@TestConfiguration(proxyBeanMethods = false)
class SourcePayloadProcessingFixedClockConfiguration {
    @Bean
    @Primary
    fun sourcePayloadProcessingFixedClock(): Clock = Clock.fixed(FIXED_INSTANT, ZoneId.of("Asia/Seoul"))

    companion object {
        private val FIXED_INSTANT: Instant = Instant.parse("2026-06-23T00:00:00Z")
    }
}
