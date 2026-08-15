package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.ReopenableProcurementCompanyReportUploadSource
import kr.co.mate.mate_api.application.service.companyprofile.report.SyntheticProcurementCompanyReportFixture
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import java.io.InputStream
import java.time.LocalDate
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@TestPropertySource(
    properties = [
        "mate.company-profile.report-ingestion.max-file-bytes=1024",
        "mate.company-profile.report-ingestion.max-rows=1",
    ],
)
class ProcurementCompanyReportLimitFailurePersistenceTest {
    @Autowired
    private lateinit var useCase: IngestProcurementCompanyReportUseCase

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `declared size가 작아도 actual stream byte limit 413과 FAILED snapshot을 남긴다`() {
        val reportName = uniqueReportName()
        val delegate = SyntheticProcurementCompanyReportFixture.source("x".repeat(600))
        val misleadingSizeSource = DeclaredSizeUploadSource(delegate, declaredSizeBytes = 1)

        val exception = assertThrows<MateException> { useCase.ingest(command(reportName, misleadingSizeSource)) }

        assertThat(exception.errorCode).isEqualTo(ProcurementCompanyReportErrorCode.LIMIT_EXCEEDED)
        assertFailed(reportName, "FILE_LIMIT_EXCEEDED")
    }

    @Test
    fun `row limit 413은 parsing transaction 밖 FAILED snapshot을 남긴다`() {
        val reportName = uniqueReportName()

        val exception =
            assertThrows<MateException> {
                useCase.ingest(command(reportName, SyntheticProcurementCompanyReportFixture.source()))
            }

        assertThat(exception.errorCode).isEqualTo(ProcurementCompanyReportErrorCode.LIMIT_EXCEEDED)
        assertFailed(reportName, "ROW_LIMIT_EXCEEDED")
    }

    private fun assertFailed(
        reportName: String,
        failureCode: String,
    ) {
        val snapshot =
            jdbc.queryForMap(
                "SELECT status, failure_code FROM procurement_company_report_snapshots WHERE report_name=?",
                reportName,
            )
        assertThat(snapshot)
            .containsEntry("status", "FAILED")
            .containsEntry("failure_code", failureCode)
    }

    private fun command(
        reportName: String,
        source: ReopenableProcurementCompanyReportUploadSource,
    ) = IngestProcurementCompanyReportCommand(
        idempotencyKey = UUID.randomUUID(),
        reportName = reportName,
        snapshotDate = LocalDate.of(2026, 1, 1),
        uploadSource = source,
    )

    private fun uniqueReportName(): String = "report-limit-${UUID.randomUUID()}"

    private class DeclaredSizeUploadSource(
        private val delegate: ReopenableProcurementCompanyReportUploadSource,
        override val declaredSizeBytes: Long,
    ) : ReopenableProcurementCompanyReportUploadSource {
        override val originalFilename: String? = "synthetic.csv"

        override fun openStream(): InputStream = delegate.openStream()

        override fun toString(): String = "DeclaredSizeUploadSource(content=[REDACTED])"
    }
}
