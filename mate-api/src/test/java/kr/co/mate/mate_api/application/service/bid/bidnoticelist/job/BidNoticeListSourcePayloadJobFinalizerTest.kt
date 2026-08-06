package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeListSourcePayloadJobFinalizerTest {
    @Autowired
    private lateinit var finalizer: BidNoticeListSourcePayloadJobFinalizer

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val jsonMapper = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("응답 전체 오류는 성공 0, 실패 itemCount와 메시지를 함께 FAILED로 확정한다")
    fun finalize_batchFailure_atomicallyCompletesFailedJob() {
        val claim = insertProcessingJob(itemCount = 4)
        val processedAt = claim.processingStartedAt.plusSeconds(1)

        val finalized =
            finalizer.finalize(
                claim,
                BidNoticeListSourcePayloadPreparedResult.BatchFailure(
                    sourcePayloadId = 11L,
                    itemCount = 4,
                    processedAt = processedAt,
                    errorMessage = "invalid envelope",
                ),
            )

        val row = jdbcTemplate.queryForMap("SELECT * FROM nara_source_payload_processing_jobs WHERE id = ?", claim.jobId)
        assertThat(finalized).isTrue()
        assertThat(row["status"]).isEqualTo("FAILED")
        assertThat(row["succeeded_item_count"]).isEqualTo(0)
        assertThat(row["failed_item_count"]).isEqualTo(4)
        assertThat(row["excluded_item_count"]).isEqualTo(0)
        assertThat(row["error_message"]).isEqualTo("invalid envelope")
    }

    @Test
    @DisplayName("현재 token이 아닌 worker는 응답 전체 오류도 확정하지 않는다")
    fun finalize_batchFailureWithStaleToken_skipsCompletion() {
        val claim = insertProcessingJob(itemCount = 2)

        val finalized =
            finalizer.finalize(
                claim.copy(processingToken = UUID.randomUUID()),
                BidNoticeListSourcePayloadPreparedResult.BatchFailure(
                    sourcePayloadId = 11L,
                    itemCount = 2,
                    processedAt = claim.processingStartedAt.plusSeconds(1),
                    errorMessage = "invalid envelope",
                ),
            )

        val status =
            jdbcTemplate.queryForObject(
                "SELECT status FROM nara_source_payload_processing_jobs WHERE id = ?",
                String::class.java,
                claim.jobId,
            )
        assertThat(finalized).isFalse()
        assertThat(status).isEqualTo("PROCESSING")
    }

    @Test
    @DisplayName("결과 확정 중 후속 저장이 실패하면 공고와 Job 완료 상태를 함께 rollback한다")
    fun finalize_pageWriteFailure_rollsBackNoticeAndJobCompletion() {
        val claim = insertProcessingJob(itemCount = 1)
        val prepared =
            BidNoticeListSourcePayloadPreparedResult.Page(
                sourcePayloadId = 11L,
                itemCount = 1,
                processedAt = claim.processingStartedAt.plusSeconds(1),
                collectionRunId = Long.MAX_VALUE,
                collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                parseResult =
                    NaraBidNoticeListParseResult(
                        parsedItems =
                            listOf(
                                NaraBidNoticeListParsedItem(
                                    itemIndex = 0,
                                    bidNtceNo = "ROLLBACK-NOTICE",
                                    bidNtceOrd = "00",
                                    bidType = BidType.CONSTRUCTION,
                                    sourceVersionAt = OffsetDateTime.parse("2026-07-15T08:00:00+09:00"),
                                    sourceItemKey = "ROLLBACK-NOTICE-00",
                                    rawItemJson = jsonMapper.readTree("{\"bidNtceNm\":\"rollback\"}"),
                                ),
                            ),
                        itemFailures = emptyList(),
                    ),
                upsertCommands =
                    listOf(
                        BidNoticeUpsertCommand(
                            bidNtceNo = "ROLLBACK-NOTICE",
                            bidNtceOrd = "00",
                            sourceVersionAt = OffsetDateTime.parse("2026-07-15T08:00:00+09:00"),
                            noticeName = "rollback",
                        ),
                    ),
            )

        assertThatThrownBy { finalizer.finalize(claim, prepared) }
            .isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bid_notices WHERE bid_ntce_no = ?",
                Int::class.java,
                "ROLLBACK-NOTICE",
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM nara_source_payload_processing_jobs WHERE id = ?",
                String::class.java,
                claim.jobId,
            ),
        ).isEqualTo("PROCESSING")
    }

    private fun insertProcessingJob(itemCount: Int): NaraSourcePayloadJobClaimResult {
        val token = UUID.randomUUID()
        val startedAt = OffsetDateTime.parse("2026-07-15T09:00:00+09:00")
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, business_type, query_type, status, processing_token,
                        processing_started_at, processing_attempt_count, item_count
                    ) VALUES ('BID_NOTICE_LIST', ?, 'CONSTRUCTION', 'REGISTERED_AT', 'PROCESSING', ?, ?, 1, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "request-${UUID.randomUUID()}",
                    token,
                    startedAt,
                    itemCount,
                ),
            )
        return NaraSourcePayloadJobClaimResult(
            jobId = jobId,
            payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
            requestKey = "request-key",
            processingToken = token,
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = startedAt,
            businessType = BidType.CONSTRUCTION,
            itemCount = itemCount,
            collectionRunId = null,
            collectionOperation = null,
            pageNo = null,
        )
    }
}
