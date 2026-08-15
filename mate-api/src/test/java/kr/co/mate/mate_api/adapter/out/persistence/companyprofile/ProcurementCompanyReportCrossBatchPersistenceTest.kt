package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotPersistencePort
import kr.co.mate.mate_api.application.service.companyprofile.report.SyntheticProcurementCompanyReportFixture
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import java.time.LocalDate
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@TestPropertySource(properties = ["mate.company-profile.report-ingestion.batch-size=1"])
class ProcurementCompanyReportCrossBatchPersistenceTest {
    @Autowired
    private lateinit var useCase: IngestProcurementCompanyReportUseCase

    @Autowired
    private lateinit var snapshotPort: ProcurementCompanyReportSnapshotPersistencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `DB에 commit된 first observation으로 batch 경계 밖 duplicate capability와 certification conflict를 판정한다`() {
        val reportName = "cross-batch-${UUID.randomUUID()}"
        val text =
            buildString {
                appendLine(HEADER)
                appendLine(row("지반조성·포장공사업", "100", "Y"))
                appendLine(row("지반조성·포장공사업", "100", "Y"))
                appendLine(row("지반조성·포장공사업", "200", "Y"))
                appendLine(row("포장공사업", "300", "N"))
            }

        val result =
            useCase.ingest(
                IngestProcurementCompanyReportCommand(
                    idempotencyKey = UUID.randomUUID(),
                    reportName = reportName,
                    snapshotDate = LocalDate.of(2026, 1, 1),
                    uploadSource = SyntheticProcurementCompanyReportFixture.source(text),
                ),
            )

        assertThat(result.status).isEqualTo(ProcurementCompanyReportSnapshotStatus.PARTIALLY_PROCESSED)
        assertThat(result.totalRowCount).isEqualTo(4)
        assertThat(result.successRowCount).isEqualTo(1)
        assertThat(result.duplicateRowCount).isEqualTo(1)
        assertThat(result.failureRowCount).isEqualTo(2)
        assertThat(result.companyCount).isEqualTo(1)
        assertThat(snapshotPort.findLatestAuthoritative(reportName)).isNull()
        assertThat(
            jdbc.queryForList(
                "SELECT error_code FROM procurement_company_report_failures WHERE snapshot_id=? ORDER BY source_row_number",
                String::class.java,
                result.snapshotId,
            ),
        ).containsExactly("CAPABILITY_OBSERVATION_CONFLICT", "CERTIFICATION_CONFLICT")
        assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM procurement_company_capability_observations capability
                JOIN procurement_company_report_companies company ON company.id=capability.report_company_id
                WHERE company.snapshot_id=?
                """.trimIndent(),
                Int::class.java,
                result.snapshotId,
            ),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM procurement_company_certification_observations certification
                JOIN procurement_company_report_companies company ON company.id=certification.report_company_id
                WHERE company.snapshot_id=?
                """.trimIndent(),
                Int::class.java,
                result.snapshotId,
            ),
        ).isEqualTo(3)
        assertThat(
            jdbc.queryForObject(
                """
                SELECT capability.raw_amount_text FROM procurement_company_capability_observations capability
                JOIN procurement_company_report_companies company ON company.id=capability.report_company_id
                WHERE company.snapshot_id=?
                """.trimIndent(),
                String::class.java,
                result.snapshotId,
            ),
        ).isEqualTo("100")
    }

    @Test
    fun `회사 evidence 사업자번호와 comma 표기가 달라도 canonical capability는 cross batch duplicate다`() {
        val reportName = "canonical-duplicate-${UUID.randomUUID()}"
        val text =
            buildString {
                appendLine(HEADER)
                appendLine(
                    row(
                        industry = "지반조성·포장공사업",
                        amount = "1,000",
                        women = "Y",
                        companyName = "첫 회사명",
                        businessNumber = "124-81-00998",
                        companyType = "일반",
                    ),
                )
                appendLine(
                    row(
                        industry = "지반조성·포장공사업",
                        amount = "1000",
                        women = "Y",
                        companyName = "다른 회사명",
                        businessNumber = "1248100998",
                        companyType = "중소기업",
                    ),
                )
            }

        val result =
            useCase.ingest(
                IngestProcurementCompanyReportCommand(
                    idempotencyKey = UUID.randomUUID(),
                    reportName = reportName,
                    snapshotDate = LocalDate.of(2026, 1, 2),
                    uploadSource = SyntheticProcurementCompanyReportFixture.source(text),
                ),
            )

        assertThat(result.status).isEqualTo(ProcurementCompanyReportSnapshotStatus.PROCESSED)
        assertThat(result.totalRowCount).isEqualTo(2)
        assertThat(result.successRowCount).isEqualTo(1)
        assertThat(result.duplicateRowCount).isEqualTo(1)
        assertThat(result.failureRowCount).isZero()
        assertThat(result.companyCount).isEqualTo(1)
        assertThat(snapshotPort.findLatestAuthoritative(reportName)?.id).isEqualTo(result.snapshotId)
        assertThat(
            jdbc.queryForObject(
                """
                SELECT raw_company_name || '|' || raw_company_type
                FROM procurement_company_report_companies
                WHERE snapshot_id=?
                """.trimIndent(),
                String::class.java,
                result.snapshotId,
            ),
        ).isEqualTo("첫 회사명|일반")
        assertThat(
            jdbc.queryForObject(
                """
                SELECT capability.raw_amount_text
                FROM procurement_company_capability_observations capability
                JOIN procurement_company_report_companies company ON company.id=capability.report_company_id
                WHERE company.snapshot_id=?
                """.trimIndent(),
                String::class.java,
                result.snapshotId,
            ),
        ).isEqualTo("1,000")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM procurement_company_report_failures WHERE snapshot_id=?",
                Int::class.java,
                result.snapshotId,
            ),
        ).isZero()
    }

    private fun row(
        industry: String,
        amount: String,
        women: String,
        companyName: String = "합성회사",
        businessNumber: String = "124-81-00998",
        companyType: String = "일반",
    ) = "$companyName\t$businessNumber\t$companyType\t$industry\tY\t$women\tN\t\t$amount"

    private companion object {
        const val HEADER =
            "업체명\t사업자등록번호\t기업구분\t면허업종\t대표면허여부\t여성기업인증여부\t장애인기업인증여부\t사회적기업인증여부\t시공능력평가금액"
    }
}
