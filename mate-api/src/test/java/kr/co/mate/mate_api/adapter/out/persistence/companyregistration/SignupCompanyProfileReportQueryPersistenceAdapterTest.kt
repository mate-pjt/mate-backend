package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportUseCase
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportQueryPort
import kr.co.mate.mate_api.application.service.companyprofile.report.SyntheticProcurementCompanyReportFixture
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class SignupCompanyProfileReportQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var ingest: IngestProcurementCompanyReportUseCase

    @Autowired
    private lateinit var query: SignupCompanyProfileReportQueryPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `고정 snapshot의 exact 회사에서 대표면허 금액과 실제 인증 row만 source와 함께 반환한다`() {
        val snapshotDate = LocalDate.now().minusDays(1)
        val result =
            ingest.ingest(
                IngestProcurementCompanyReportCommand(
                    UUID.randomUUID(),
                    "signup-profile-${UUID.randomUUID()}",
                    snapshotDate,
                    SyntheticProcurementCompanyReportFixture.source(
                        buildString {
                            appendLine(HEADER)
                            appendLine(row("지반조성·포장공사업", "900", "N"))
                            appendLine(row("금속창호·지붕건축물조립공사업", "300", "Y"))
                        },
                    ),
                ),
            )
        jdbc.update(
            """
            DELETE FROM procurement_company_certification_observations certification
            USING procurement_company_report_companies company
            WHERE certification.report_company_id=company.id
              AND company.snapshot_id=?
              AND certification.certification_type='SOCIAL_ENTERPRISE'
            """.trimIndent(),
            result.snapshotId,
        )

        val profile = query.findPinned(BusinessNumber("1248100998"), result.snapshotId)

        assertThat(profile?.amountKrw).isEqualByComparingTo("300")
        assertThat(profile?.representativeLicenseStatus).isEqualTo(SignupCompanyEvidenceStatus.YES)
        assertThat(profile?.capabilitySourceSnapshotDate).isEqualTo(snapshotDate)
        assertThat(profile?.certifications?.get(ProcurementCompanyCertificationType.WOMEN_OWNED)?.status)
            .isEqualTo(SignupCompanyEvidenceStatus.YES)
        assertThat(profile?.certifications?.get(ProcurementCompanyCertificationType.WOMEN_OWNED)?.sourceSnapshotDate)
            .isEqualTo(snapshotDate)
        assertThat(profile?.certifications?.get(ProcurementCompanyCertificationType.SOCIAL_ENTERPRISE)?.status)
            .isEqualTo(SignupCompanyEvidenceStatus.UNKNOWN)
        assertThat(profile?.certifications?.get(ProcurementCompanyCertificationType.SOCIAL_ENTERPRISE)?.sourceSnapshotDate)
            .isNull()
        assertThat(query.findPinned(BusinessNumber("1234567891"), result.snapshotId)).isNull()
        assertThat(query.findLatest(BusinessNumber("1248100998"))).isEqualTo(profile)
    }

    private fun row(
        industry: String,
        amount: String,
        representative: String,
    ) = "합성회사\t124-81-00998\t일반\t$industry\t$representative\tY\tN\t\t$amount"

    private companion object {
        const val HEADER =
            "업체명\t사업자등록번호\t기업구분\t면허업종\t대표면허여부\t여성기업인증여부\t장애인기업인증여부\t사회적기업인증여부\t시공능력평가금액"
    }
}
