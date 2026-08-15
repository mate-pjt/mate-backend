package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.service.companyprofile.report.FinalizeProcurementCompanyReportSnapshotService
import kr.co.mate.mate_api.application.service.companyprofile.report.ProcurementCompanyReportIngestionSummary
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class ProcurementCompanyReportFinalizerJobAtomicityTest {
    @Autowired
    private lateinit var finalizer: FinalizeProcurementCompanyReportSnapshotService

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `PROCESSED CAS 뒤 job insert 실패는 snapshot 전이도 rollback한다`() {
        val snapshotId = insertProcessingSnapshot()
        installFailingJobTrigger()
        try {
            assertThatThrownBy { finalizer.complete(snapshotId, SUCCESS_SUMMARY) }
                .isInstanceOf(RuntimeException::class.java)
        } finally {
            removeFailingJobTrigger()
        }

        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM procurement_company_report_snapshots WHERE id=?",
                String::class.java,
                snapshotId,
            ),
        ).isEqualTo("PROCESSING")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_profile_report_projection_jobs WHERE snapshot_id=?",
                Long::class.java,
                snapshotId,
            ),
        ).isZero()
    }

    @Test
    fun `PARTIALLY_PROCESSED finalizer는 authoritative job을 만들지 않는다`() {
        val snapshotId = insertProcessingSnapshot()
        finalizer.complete(
            snapshotId,
            ProcurementCompanyReportIngestionSummary(2, 1, 1, 0, 1, 1),
        )

        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM procurement_company_report_snapshots WHERE id=?",
                String::class.java,
                snapshotId,
            ),
        ).isEqualTo("PARTIALLY_PROCESSED")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_profile_report_projection_jobs WHERE snapshot_id=?",
                Long::class.java,
                snapshotId,
            ),
        ).isZero()
    }

    private fun installFailingJobTrigger() {
        jdbc.execute(
            """
            CREATE OR REPLACE FUNCTION fail_company_profile_projection_job_insert()
            RETURNS TRIGGER LANGUAGE plpgsql AS ${'$'}${'$'}
            BEGIN
                RAISE EXCEPTION 'projection job insert rejected';
            END;
            ${'$'}${'$'}
            """.trimIndent(),
        )
        jdbc.execute(
            """
            CREATE TRIGGER fail_company_profile_projection_job_insert_trigger
            BEFORE INSERT ON company_profile_report_projection_jobs
            FOR EACH ROW EXECUTE FUNCTION fail_company_profile_projection_job_insert()
            """.trimIndent(),
        )
    }

    private fun removeFailingJobTrigger() {
        jdbc.execute(
            "DROP TRIGGER IF EXISTS fail_company_profile_projection_job_insert_trigger ON company_profile_report_projection_jobs",
        )
        jdbc.execute("DROP FUNCTION IF EXISTS fail_company_profile_projection_job_insert()")
    }

    private fun insertProcessingSnapshot(): UUID {
        val snapshotId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO procurement_company_report_snapshots
                (id, source, report_name, snapshot_date, original_filename, content_sha256, status,
                 uploaded_at, processing_started_at, created_at, updated_at)
            VALUES (?, 'G2B_REPORT', 'UI-ADOAAA-010R', ?, 'synthetic.tsv', ?, 'PROCESSING', ?, ?, ?, ?)
            """.trimIndent(),
            snapshotId,
            LocalDate.of(2026, 8, 14),
            snapshotId.toString().replace("-", "").padEnd(64, '0'),
            NOW.minusSeconds(1),
            NOW,
            NOW.minusSeconds(1),
            NOW,
        )
        return snapshotId
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00Z")
        val SUCCESS_SUMMARY = ProcurementCompanyReportIngestionSummary(1, 1, 0, 0, 1, 1)
    }
}
