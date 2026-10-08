package kr.co.mate.mate_api.application.service.bid.participationregion.job

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeItem
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
// TRUNCATE CASCADE가 업종 seed까지 지우므로 다음 클래스가 이 DB를 재사용하지 않게 한다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BidNoticeParticipationRegionSourcePayloadJobFinalizerTest {
    @Autowired
    private lateinit var finalizer: BidNoticeParticipationRegionSourcePayloadJobFinalizer

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_participation_region_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @AfterEach
    fun removeFailureTrigger() {
        jdbcTemplate.execute("DROP TRIGGER IF EXISTS reject_job_completion ON nara_source_payload_processing_jobs")
        jdbcTemplate.execute("DROP FUNCTION IF EXISTS reject_job_completion()")
    }

    @Test
    @DisplayName("응답 전체 실패는 원문을 변경하지 않고 Job에만 기록한다")
    fun finalize_batchFailure_updatesOnlyJob() {
        val fixture = insertProcessingFixture()

        val finalized = finalizer.finalize(fixture.claim, fixture.preparedResult)

        assertThat(finalized).isTrue()
        assertThat(rowCount("bid_notice_participation_region_source_payloads")).isEqualTo(1)
        assertThat(findStatus("nara_source_payload_processing_jobs", fixture.claim.jobId)).isEqualTo("FAILED")
    }

    @Test
    @DisplayName("Job 완료 저장에서 DB 오류가 나면 앞서 저장한 참가가능지역 결과도 rollback된다")
    fun finalize_jobCompletionFailure_rollsBackParticipationRegionResult() {
        val fixture = insertProcessingFixture(normalize = true)
        insertBidNotice()
        installJobCompletionFailureTrigger()

        assertThatThrownBy { finalizer.finalize(fixture.claim, fixture.preparedResult) }
            .isInstanceOf(RuntimeException::class.java)

        assertThat(rowCount("bid_notice_participation_regions")).isZero()
        assertThat(findStatus("nara_source_payload_processing_jobs", fixture.claim.jobId)).isEqualTo("PROCESSING")
    }

    @Test
    @DisplayName("현재 token이 아닌 worker는 참가가능지역 결과를 저장하지 않는다")
    fun finalize_staleToken_skipsAllWrites() {
        val fixture = insertProcessingFixture(normalize = true)
        insertBidNotice()
        val staleClaim = fixture.claim.copy(processingToken = UUID.randomUUID())

        val finalized = finalizer.finalize(staleClaim, fixture.preparedResult)

        assertThat(finalized).isFalse()
        assertThat(rowCount("bid_notice_participation_regions")).isZero()
        assertThat(findStatus("nara_source_payload_processing_jobs", fixture.claim.jobId)).isEqualTo("PROCESSING")
    }

    private fun insertProcessingFixture(normalize: Boolean = false): Fixture {
        val token = UUID.randomUUID()
        val startedAt = OffsetDateTime.parse("2026-07-13T10:00:00+09:00")
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, status, processing_token, processing_started_at,
                        processing_attempt_count, item_count
                    ) VALUES (?, ?, 'PROCESSING', ?, ?, 1, 1)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    NaraSourcePayloadType.PARTICIPATION_REGION.name,
                    "request-key-${UUID.randomUUID()}",
                    token,
                    startedAt,
                ),
            )
        val sourcePayloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_participation_region_source_payloads (
                        source, operation, request_key, request_params, payload_json, fetched_at,
                        item_count, request_scope, processing_job_id
                    ) VALUES ('NARA', 'getParticipationRegion', ?, '{}'::jsonb, '{}'::jsonb, ?, 1, 'BID_NOTICE', ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "payload-$jobId",
                    startedAt,
                    jobId,
                ),
            )
        val claim =
            NaraSourcePayloadJobClaimResult(
                jobId = jobId,
                payloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
                requestKey = "request-key",
                processingToken = token,
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingAttemptCount = 1,
                processingStartedAt = startedAt,
                itemCount = 1,
                collectionRunId = null,
                collectionOperation = null,
                pageNo = null,
            )
        val preparedResult =
            if (normalize) {
                BidNoticeParticipationRegionSourcePayloadPreparedResult.Normalize(
                    BidNoticeParticipationRegionNormalizeCommand(
                        sourcePayloadId = sourcePayloadId,
                        parsedItems =
                            listOf(
                                BidNoticeParticipationRegionNormalizeItem(
                                    itemIndex = 0,
                                    bidNtceNo = "R25BK00989566",
                                    bidNtceOrd = "000",
                                    sourceItemKey = "R25BK00989566:000:1:광주광역시",
                                    limitSequenceNo = 1,
                                    rawRegionName = "광주광역시",
                                    normalizedRegionName = "광주광역시",
                                    regionId = null,
                                    mappingStatus = BidNoticeParticipationRegionMappingStatus.UNMATCHED,
                                    rawItemJson = JsonMapper.builder().build().readTree("{}"),
                                ),
                            ),
                        itemFailures = emptyList(),
                        itemCount = 1,
                        normalizedAt = startedAt.plusSeconds(1),
                    ),
                )
            } else {
                BidNoticeParticipationRegionSourcePayloadPreparedResult.BatchFailure(
                    itemCount = 1,
                    errorMessage = "invalid envelope",
                    processedAt = startedAt.plusSeconds(1),
                )
            }
        return Fixture(claim, sourcePayloadId, preparedResult)
    }

    private fun insertBidNotice() {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES ('R25BK00989566', '000', '테스트 공고', 'CONSTRUCTION', 'NORMAL')
            """.trimIndent(),
        )
    }

    private fun installJobCompletionFailureTrigger() {
        jdbcTemplate.execute(
            """
            CREATE FUNCTION reject_job_completion() RETURNS trigger AS ${'$'}${'$'}
            BEGIN
                IF NEW.status IN ('FAILED', 'PROCESSED', 'PARTIALLY_PROCESSED') THEN
                    RAISE EXCEPTION 'forced job completion failure';
                END IF;
                RETURN NEW;
            END;
            ${'$'}${'$'} LANGUAGE plpgsql
            """.trimIndent(),
        )
        jdbcTemplate.execute(
            """
            CREATE TRIGGER reject_job_completion
            BEFORE UPDATE ON nara_source_payload_processing_jobs
            FOR EACH ROW EXECUTE FUNCTION reject_job_completion()
            """.trimIndent(),
        )
    }

    private fun findStatus(
        table: String,
        id: Long,
    ): String = requireNotNull(jdbcTemplate.queryForObject("SELECT status FROM $table WHERE id = ?", String::class.java, id))

    private fun rowCount(table: String): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $table", Int::class.java) ?: 0

    private data class Fixture(
        val claim: NaraSourcePayloadJobClaimResult,
        val sourcePayloadId: Long,
        val preparedResult: BidNoticeParticipationRegionSourcePayloadPreparedResult,
    )
}
