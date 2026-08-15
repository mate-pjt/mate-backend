package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionJobPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionTargetPort
import kr.co.mate.mate_api.application.service.companyprofile.projection.job.CompanyProfileReportProjectionJobTransactionService
import kr.co.mate.mate_api.domain.companyprofile.projection.AuthoritativeReportSnapshotProcessedFact
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionCompanyFailure
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionPageResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyProfileReportProjectionJobPersistenceTest {
    @Autowired
    private lateinit var jobPort: CompanyProfileReportProjectionJobPort

    @Autowired
    private lateinit var targetPort: CompanyProfileReportProjectionTargetPort

    @Autowired
    private lateinit var transactionService: CompanyProfileReportProjectionJobTransactionService

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun clearJobs() {
        jdbc.update("DELETE FROM company_profile_report_projection_job_failures")
        jdbc.update("DELETE FROM company_profile_report_projection_jobs")
    }

    @Test
    fun `같은 snapshot record replay와 동시 claim은 job과 claim을 각각 하나만 만든다`() {
        val snapshotId = insertSnapshot()
        val fact = AuthoritativeReportSnapshotProcessedFact(snapshotId, NOW)
        jobPort.record(fact)
        jobPort.record(fact)
        assertThat(jobCount()).isEqualTo(1)

        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures =
                List(2) {
                    pool.submit(
                        Callable {
                            start.await()
                            transactionService.claimNext(UUID.randomUUID())
                        },
                    )
                }
            start.countDown()
            assertThat(futures.mapNotNull { it.get() }).hasSize(1)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `expired page result는 cursor를 전진시키지 않고 recovery 뒤에도 old fence가 거절된다`() {
        val snapshotId = insertSnapshot()
        jobPort.record(AuthoritativeReportSnapshotProcessedFact(snapshotId, NOW))
        val claim = requireNotNull(transactionService.claimNext(UUID.randomUUID()))
        val attemptStarted = OffsetDateTime.now().minusSeconds(10)
        jdbc.update(
            """
            UPDATE company_profile_report_projection_jobs
            SET last_attempt_started_at=?, lease_until=?, updated_at=? WHERE id=?
            """.trimIndent(),
            attemptStarted,
            attemptStarted.plusSeconds(1),
            attemptStarted,
            claim.jobId,
        )
        val page = CompanyProfileReportProjectionPageResult(claim.targetCompanyIdUpperBound, 0, 0, emptyList())

        assertThat(transactionService.advance(claim, page)).isFalse()
        assertThat(
            jdbc.queryForObject(
                "SELECT cursor_company_id FROM company_profile_report_projection_jobs WHERE id=?",
                Long::class.java,
                claim.jobId,
            ),
        ).isEqualTo(claim.cursorCompanyId)
        assertThat(transactionService.recoverOneExpired()).isTrue()
        assertThat(transactionService.advance(claim, page)).isFalse()
        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM company_profile_report_projection_jobs WHERE id=?",
                String::class.java,
                claim.jobId,
            ),
        ).isEqualTo("TRANSIENT_FAILURE")
    }

    @Test
    fun `page continuation은 fixed upper bound에서 terminal하고 active registered target은 report row와 무관하다`() {
        val registeredCompanyId = insertCompany(activeMembership = true)
        val unregisteredCompanyId = insertCompany(activeMembership = false)
        val targets = targetPort.findActiveRegisteredCompanyIds(0, unregisteredCompanyId, 200)
        assertThat(targets).contains(registeredCompanyId).doesNotContain(unregisteredCompanyId)

        val snapshotId = insertSnapshot()
        jobPort.record(AuthoritativeReportSnapshotProcessedFact(snapshotId, NOW))
        val claim = requireNotNull(transactionService.claimNext(UUID.randomUUID()))
        assertThat(
            transactionService.advance(
                claim,
                CompanyProfileReportProjectionPageResult(
                    nextCursorCompanyId = claim.targetCompanyIdUpperBound,
                    processedCompanyCount = 1,
                    failedCompanyCount = 0,
                    failures = emptyList(),
                ),
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForMap(
                "SELECT status, cursor_company_id FROM company_profile_report_projection_jobs WHERE id=?",
                claim.jobId,
            ),
        ).containsEntry("status", "COMPLETED")
            .containsEntry("cursor_company_id", claim.targetCompanyIdUpperBound)
    }

    @Test
    fun `per-company source anomaly는 bounded failure와 PARTIALLY_COMPLETED로 보존된다`() {
        val companyId = insertCompany(activeMembership = true)
        val snapshotId = insertSnapshot()
        jobPort.record(AuthoritativeReportSnapshotProcessedFact(snapshotId, NOW))
        val claim = requireNotNull(transactionService.claimNext(UUID.randomUUID()))

        assertThat(
            transactionService.advance(
                claim,
                CompanyProfileReportProjectionPageResult(
                    nextCursorCompanyId = claim.targetCompanyIdUpperBound,
                    processedCompanyCount = 0,
                    failedCompanyCount = 1,
                    failures = listOf(CompanyProfileReportProjectionCompanyFailure(companyId, "SOURCE_LIMIT_EXCEEDED")),
                ),
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM company_profile_report_projection_jobs WHERE id=?",
                String::class.java,
                claim.jobId,
            ),
        ).isEqualTo("PARTIALLY_COMPLETED")
        assertThat(
            jdbc.queryForMap(
                "SELECT company_id, failure_code FROM company_profile_report_projection_job_failures WHERE job_id=?",
                claim.jobId,
            ),
        ).containsEntry("company_id", companyId)
            .containsEntry("failure_code", "SOURCE_LIMIT_EXCEEDED")
    }

    private fun insertSnapshot(): UUID {
        val snapshotId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO procurement_company_report_snapshots
                (id, source, report_name, snapshot_date, original_filename, content_sha256, status,
                 total_row_count, success_row_count, failure_row_count, duplicate_row_count, company_count,
                 uploaded_at, processing_started_at, processed_at, created_at, updated_at)
            VALUES (?, 'G2B_REPORT', 'UI-ADOAAA-010R', ?, 'synthetic.tsv', ?, 'PROCESSED',
                    1, 1, 0, 0, 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            snapshotId,
            LocalDate.of(2026, 8, 14),
            snapshotId.toString().replace("-", "").padEnd(64, '0'),
            NOW.minusSeconds(2),
            NOW.minusSeconds(1),
            NOW,
            NOW.minusSeconds(2),
            NOW,
        )
        return snapshotId
    }

    private fun insertCompany(activeMembership: Boolean): Long {
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies(type, company_name, business_number, representative_name, verification_status)
                    VALUES ('CONSTRUCTION', 'projection-target', ?, 'representative', 'LEGACY') RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    nextBusinessNumber(),
                ),
            )
        if (activeMembership) {
            val accountId =
                requireNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO accounts(email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                        Long::class.java,
                        "projection-${UUID.randomUUID()}@example.com",
                    ),
                )
            jdbc.update(
                """
                INSERT INTO company_memberships(account_id, company_id, role, status, joined_at, created_at, updated_at)
                VALUES (?, ?, 'ADMIN', 'ACTIVE', ?, ?, ?)
                """.trimIndent(),
                accountId,
                companyId,
                NOW,
                NOW,
                NOW,
            )
        }
        return companyId
    }

    private fun jobCount(): Long =
        requireNotNull(jdbc.queryForObject("SELECT count(*) FROM company_profile_report_projection_jobs", Long::class.java))

    private fun nextBusinessNumber(): String =
        UUID
            .randomUUID()
            .mostSignificantBits
            .toULong()
            .toString()
            .takeLast(10)
            .padStart(10, '1')

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00Z")
    }
}
