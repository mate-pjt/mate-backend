package kr.co.mate.mate_api.domain.companyprofile.report

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigInteger

class ProcurementCompanyReportObservationMergePolicyTest {
    @Test
    fun `capability canonical fingerprint는 nullable amount와 representative tri-state를 구분한다`() {
        val baselineFingerprint = fingerprint(BigInteger("1000"), true)

        assertThat(fingerprint(BigInteger("1000"), true)).isEqualTo(baselineFingerprint)
        assertThat(fingerprint(null, true)).isNotEqualTo(baselineFingerprint)
        assertThat(fingerprint(BigInteger.ZERO, true)).isNotEqualTo(fingerprint(null, true))
        assertThat(fingerprint(BigInteger("1000"), false)).isNotEqualTo(baselineFingerprint)
        assertThat(fingerprint(BigInteger("1000"), null)).isNotEqualTo(baselineFingerprint)
    }

    @Test
    fun `certification은 empty stored면 NEW이고 같은 값은 SAME이며 다른 값은 CONFLICT다`() {
        val expected = certifications(ProcurementCompanyCertificationStatus.YES)

        assertThat(
            ProcurementCompanyReportObservationMergePolicy.decideCertification(emptyMap(), expected),
        ).isEqualTo(ProcurementCompanyCertificationMergeDecision.NEW)
        assertThat(
            ProcurementCompanyReportObservationMergePolicy.decideCertification(expected, expected),
        ).isEqualTo(ProcurementCompanyCertificationMergeDecision.SAME)
        assertThat(
            ProcurementCompanyReportObservationMergePolicy.decideCertification(
                certifications(ProcurementCompanyCertificationStatus.NO),
                expected,
            ),
        ).isEqualTo(ProcurementCompanyCertificationMergeDecision.CONFLICT)
    }

    @Test
    fun `capability는 기존 fingerprint 유무와 동일성으로 NEW DUPLICATE CONFLICT를 판정한다`() {
        val candidateFingerprint = fingerprint(BigInteger("1000"), true)

        assertThat(
            ProcurementCompanyReportObservationMergePolicy.decideCapability(null, candidateFingerprint),
        ).isEqualTo(ProcurementCompanyCapabilityMergeDecision.NEW)
        assertThat(
            ProcurementCompanyReportObservationMergePolicy.decideCapability(candidateFingerprint, candidateFingerprint),
        ).isEqualTo(ProcurementCompanyCapabilityMergeDecision.DUPLICATE)
        assertThat(
            ProcurementCompanyReportObservationMergePolicy.decideCapability("different", candidateFingerprint),
        ).isEqualTo(ProcurementCompanyCapabilityMergeDecision.CONFLICT)
    }

    private fun fingerprint(
        amount: BigInteger?,
        representative: Boolean?,
    ): String =
        ProcurementCompanyReportObservationMergePolicy.capabilityFingerprint(
            normalizedSourceName = "토공사업",
            amountKrw = amount,
            representativeLicense = representative,
        )

    private fun certifications(womenStatus: ProcurementCompanyCertificationStatus) =
        mapOf(
            ProcurementCompanyCertificationType.WOMEN_OWNED to womenStatus,
            ProcurementCompanyCertificationType.DISABLED_OWNED to ProcurementCompanyCertificationStatus.NO,
            ProcurementCompanyCertificationType.SOCIAL_ENTERPRISE to ProcurementCompanyCertificationStatus.UNKNOWN,
        )
}
