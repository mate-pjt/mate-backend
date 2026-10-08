package kr.co.mate.mate_api.application.service.bid.licenselimit.job

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryCandidate
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeItem
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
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
class BidNoticeLicenseLimitSourcePayloadJobFinalizerTransactionTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Autowired
    private lateinit var finalizer: BidNoticeLicenseLimitSourcePayloadJobFinalizer

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_allowed_industries RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_requirements RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_groups RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("정규화 저장 중 DB 오류가 나면 정규화 row와 Job 완료를 함께 rollback한다")
    fun finalize_normalizeWriteFailure_rollsBackDomainRowsAndJobCompletion() {
        val claim = insertJobAndPayload()
        val prepared = normalizePrepared(claim.jobId)

        assertThatThrownBy { finalizer.finalize(claim, prepared) }
            .isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(rowCount("bid_notice_license_limit_groups")).isZero()
        assertThat(rowCount("bid_notice_license_limit_requirements")).isZero()
        assertThat(rowCount("bid_notice_license_limit_allowed_industries")).isZero()
        assertThat(jobStatus(claim.jobId)).isEqualTo("PROCESSING")
    }

    private fun insertJobAndPayload(): NaraSourcePayloadJobClaimResult {
        val token = UUID.randomUUID()
        val requestKey = "license-finalizer-rollback"
        val startedAt = OffsetDateTime.parse("2026-07-16T10:00:00+09:00")
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, status, processing_token, processing_started_at,
                        processing_attempt_count, item_count
                    ) VALUES ('LICENSE_LIMIT', ?, 'PROCESSING', ?, ?, 1, 1)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestKey,
                    token,
                    startedAt,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES ('ROLLBACK-LICENSE', '00', 'rollback test', 'CONSTRUCTION', 'NORMAL')
            """.trimIndent(),
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_source_payloads (
                processing_job_id, source, operation, request_key, request_params, payload_json,
                fetched_at, item_count, request_scope, raw_bid_ntce_no, raw_bid_ntce_ord,
                created_at, updated_at
            ) VALUES (?, 'NARA', 'getBidPblancListInfoLicenseLimit', ?, '{"pageNo":1}', '{"response":{}}',
                ?, 1, 'BID_NOTICE', 'ROLLBACK-LICENSE', '00', ?, ?)
            """.trimIndent(),
            jobId,
            requestKey,
            startedAt,
            startedAt,
            startedAt,
        )
        return NaraSourcePayloadJobClaimResult(
            jobId = jobId,
            payloadType = NaraSourcePayloadType.LICENSE_LIMIT,
            requestKey = requestKey,
            processingToken = token,
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = startedAt,
            itemCount = 1,
            collectionRunId = null,
            collectionOperation = null,
            pageNo = null,
        )
    }

    private fun normalizePrepared(jobId: Long) =
        BidNoticeLicenseLimitSourcePayloadPreparedResult.Normalize(
            command =
                BidNoticeLicenseLimitNormalizeCommand(
                    sourcePayloadId =
                        requireNotNull(
                            jdbcTemplate.queryForObject(
                                "SELECT id FROM bid_notice_license_limit_source_payloads WHERE processing_job_id = ?",
                                Long::class.java,
                                jobId,
                            ),
                        ),
                    parsedItems =
                        listOf(
                            BidNoticeLicenseLimitNormalizeItem(
                                itemIndex = 0,
                                bidNtceNo = "ROLLBACK-LICENSE",
                                bidNtceOrd = "00",
                                sourceItemKey = "ROLLBACK-LICENSE:00:1:1",
                                groupNo = 1,
                                sequenceNo = 1,
                                requiredLicense = null,
                                allowedIndustries =
                                    listOf(
                                        BidNoticeLicenseLimitIndustryCandidate(
                                            rawText = "x".repeat(501),
                                            name = "x".repeat(501),
                                            code = null,
                                        ),
                                    ),
                                majorFieldRaw = null,
                                rawLicenseName = null,
                                rawItemJson = jsonMapper.readTree("{}"),
                            ),
                        ),
                    itemFailures = emptyList(),
                    itemCount = 1,
                    normalizedAt = OffsetDateTime.parse("2026-07-16T10:00:01+09:00"),
                ),
            requestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE,
        )

    private fun rowCount(tableName: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Int::class.java))

    private fun jobStatus(jobId: Long): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM nara_source_payload_processing_jobs WHERE id = ?",
                String::class.java,
                jobId,
            ),
        )
}
