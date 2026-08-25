package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyProfileSource
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyCertificationReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportReadModel
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class SignupCompanyProfileResultFactoryTest {
    private val factory = SignupCompanyProfileResultFactory()

    @Test
    fun `보고서 기준일을 평가연도로 추정하지 않고 실제 source 기준일만 반환한다`() {
        val snapshotDate = LocalDate.of(2026, 8, 20)
        val result = factory.create(input(report(snapshotDate)))

        assertThat(result.capability.amountKrw).isEqualByComparingTo("1000")
        assertThat(result.capability.assessmentYear).isNull()
        assertThat(result.capability.source).isEqualTo(SignupCompanyProfileSource.G2B_REPORT)
        assertThat(result.capability.sourceSnapshotDate).isEqualTo(snapshotDate)
    }

    @Test
    fun `보고서나 인증 원본 행이 없으면 부정이 아니라 UNKNOWN이다`() {
        val withoutReport = factory.create(input(null))
        val missingRows =
            factory.create(
                input(
                    SignupCompanyProfileReportReadModel(
                        amountKrw = null,
                        representativeLicenseStatus = SignupCompanyEvidenceStatus.UNKNOWN,
                        capabilitySourceSnapshotDate = null,
                        certifications = unknownCertifications(),
                    ),
                ),
            )

        assertThat(withoutReport.capability.representativeLicenseStatus).isEqualTo(SignupCompanyEvidenceStatus.UNKNOWN)
        assertThat(withoutReport.certifications.values).allMatch { it.status == SignupCompanyEvidenceStatus.UNKNOWN }
        assertThat(missingRows.certifications.values).allMatch { it.source == null && it.sourceSnapshotDate == null }
    }

    private fun input(report: SignupCompanyProfileReportReadModel?) =
        SignupCompanyProfileResultInput(
            businessNumber = "1234567891",
            businessNumberSource = SignupCompanyProfileSource.USER_INPUT,
            companyName = null,
            representativeName = null,
            representativeNameSource = null,
            openingDate = null,
            openingDateSource = null,
            baseAddress = null,
            detailAddress = null,
            telephoneNumber = null,
            companyInformationSource = null,
            companyInformationCheckedAt = null,
            primaryIndustry = null,
            primaryIndustrySource = null,
            report = report,
        )

    private fun report(snapshotDate: LocalDate) =
        SignupCompanyProfileReportReadModel(
            amountKrw = BigDecimal("1000"),
            representativeLicenseStatus = SignupCompanyEvidenceStatus.YES,
            capabilitySourceSnapshotDate = snapshotDate,
            certifications =
                ProcurementCompanyCertificationType.entries.associateWith {
                    SignupCompanyCertificationReadModel(SignupCompanyEvidenceStatus.NO, snapshotDate)
                },
        )

    private fun unknownCertifications() =
        ProcurementCompanyCertificationType.entries.associateWith {
            SignupCompanyCertificationReadModel(SignupCompanyEvidenceStatus.UNKNOWN, null)
        }
}
