package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigInteger

class ProcurementCompanyReportFieldPolicyTest {
    private val policy = ProcurementCompanyReportFieldPolicy()

    @Test
    fun `blank amount와 0 및 일관된 정수 comma 금액을 구분한다`() {
        assertThat(success(rawRow(amount = "")).amountKrw).isNull()
        assertThat(success(rawRow(amount = "0")).amountKrw).isEqualTo(BigInteger.ZERO)
        assertThat(success(rawRow(amount = "1234")).amountKrw).isEqualTo(BigInteger("1234"))
        assertThat(success(rawRow(amount = "1,234,567")).amountKrw).isEqualTo(BigInteger("1234567"))

        assertThat(policy.parse(rawRow(amount = "01"))).isInstanceOf(ProcurementCompanyReportFieldResult.Failure::class.java)
        assertThat(policy.parse(rawRow(amount = "12,34"))).isInstanceOf(ProcurementCompanyReportFieldResult.Failure::class.java)
        assertThat(policy.parse(rawRow(amount = "-1"))).isInstanceOf(ProcurementCompanyReportFieldResult.Failure::class.java)
        assertThat(policy.parse(rawRow(amount = "1.5"))).isInstanceOf(ProcurementCompanyReportFieldResult.Failure::class.java)
    }

    @Test
    fun `Y N blank만 tri-state로 허용한다`() {
        val parsed = success(rawRow(women = "Y", disabled = "N", social = ""))

        assertThat(parsed.womenCertification).isEqualTo(ProcurementCompanyCertificationStatus.YES)
        assertThat(parsed.disabledCertification).isEqualTo(ProcurementCompanyCertificationStatus.NO)
        assertThat(parsed.socialCertification).isEqualTo(ProcurementCompanyCertificationStatus.UNKNOWN)
        assertThat(policy.parse(rawRow(women = "예"))).isInstanceOf(ProcurementCompanyReportFieldResult.Failure::class.java)
    }

    @Test
    fun `사업자번호 오류는 원문 없는 고정 failure와 비가역 digest prefix로 바꾼다`() {
        val rawBusinessNumber = "sensitive-business-number"

        val failure = policy.parse(rawRow(businessNumber = rawBusinessNumber)) as ProcurementCompanyReportFieldResult.Failure

        assertThat(failure.failure.errorCode).isEqualTo("INVALID_BUSINESS_NUMBER")
        assertThat(failure.failure.failureMessage).doesNotContain(rawBusinessNumber)
        assertThat(failure.failure.evidenceDigestPrefix).hasSize(12).doesNotContain(rawBusinessNumber)
        assertThat(rawRow(businessNumber = rawBusinessNumber).toString()).doesNotContain(rawBusinessNumber)
    }

    @Test
    fun `capability fingerprint는 회사 evidence 사업자번호 표기 금액 comma와 certification 원문에 무관하다`() {
        val first =
            success(
                rawRow(
                    companyName = "첫 회사명",
                    businessNumber = "124-81-00998",
                    companyType = "일반",
                    amount = "1,000",
                    women = "N",
                ),
            )
        val sameCapability =
            success(
                rawRow(
                    companyName = "다른 회사명",
                    businessNumber = "1248100998",
                    companyType = "중소기업",
                    amount = "1000",
                    women = "Y",
                ),
            )

        assertThat(sameCapability.capabilityFingerprint).isEqualTo(first.capabilityFingerprint)
    }

    private fun success(row: ProcurementCompanyReportRawRow) = (policy.parse(row) as ProcurementCompanyReportFieldResult.Success).row

    private fun rawRow(
        companyName: String = "합성회사",
        businessNumber: String = "124-81-00998",
        companyType: String = "일반",
        amount: String = "1,000",
        women: String = "N",
        disabled: String = "N",
        social: String = "N",
    ) = ProcurementCompanyReportRawRow(
        sourceRowNumber = 2,
        rawCompanyName = companyName,
        rawBusinessNumber = businessNumber,
        rawCompanyType = companyType,
        rawIndustryName = "토공사업",
        rawRepresentativeLicense = "Y",
        rawWomenCertification = women,
        rawDisabledCertification = disabled,
        rawSocialCertification = social,
        rawCapabilityAmount = amount,
    )
}
