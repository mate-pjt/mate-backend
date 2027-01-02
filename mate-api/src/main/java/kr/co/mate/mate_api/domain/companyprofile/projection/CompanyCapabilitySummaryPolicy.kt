package kr.co.mate.mate_api.domain.companyprofile.projection

import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import java.math.BigDecimal

/** 회사 정보에 보여 줄 시공능력 금액 하나와 대표면허 상태를 가입 화면과 같은 우선순위로 고른다. */
object CompanyCapabilitySummaryPolicy {
    /**
     * 확정 실적에 대표가 있으면 그중 가장 큰 금액을 쓴다.
     * 없으면 실적으로 저장할 수 없는 보고서 대표 행의 금액, 그것도 없으면 가장 큰 확정 실적을 쓴다.
     *
     * @param unlistedRepresentatives 금액이 없거나 업종에 연결되지 않아 확정 실적이 되지 못한 보고서 대표 행
     */
    fun summarize(
        entries: List<CompanyCapabilitySummaryCandidate>,
        unlistedRepresentatives: List<CompanyUnlistedRepresentative>,
    ): CompanyCapabilitySummary {
        val representatives = entries.filter { it.representativeLicense == true }
        val unlistedAmount = unlistedRepresentatives.mapNotNull(CompanyUnlistedRepresentative::amountKrw).maxOrNull()
        if (representatives.isEmpty() && unlistedAmount != null) {
            return CompanyCapabilitySummary(unlistedAmount, null, SignupCompanyEvidenceStatus.YES)
        }
        val selected = representatives.ifEmpty { entries }.maxByOrNull(CompanyCapabilitySummaryCandidate::amountKrw)
        return CompanyCapabilitySummary(
            amountKrw = selected?.amountKrw,
            assessmentYear = selected?.assessmentYear,
            representativeLicenseStatus =
                when {
                    representatives.isNotEmpty() || unlistedRepresentatives.isNotEmpty() -> SignupCompanyEvidenceStatus.YES
                    entries.isNotEmpty() && entries.all { it.representativeLicense == false } -> SignupCompanyEvidenceStatus.NO
                    else -> SignupCompanyEvidenceStatus.UNKNOWN
                },
        )
    }
}

/** 요약에 쓸 확정 실적의 금액·연도·대표면허 값이다. */
data class CompanyCapabilitySummaryCandidate(
    val amountKrw: BigDecimal,
    val assessmentYear: Int?,
    val representativeLicense: Boolean?,
)

/** 보고서에는 대표로 있지만 확정 실적이 되지 못한 행이며, 금액은 보고서에 없을 수 있다. */
data class CompanyUnlistedRepresentative(
    val amountKrw: BigDecimal?,
)

/** 회사 정보 카드에 그대로 보여 줄 요약이며 문자열 표현에서 금액을 숨긴다. */
data class CompanyCapabilitySummary(
    val amountKrw: BigDecimal?,
    val assessmentYear: Int?,
    val representativeLicenseStatus: SignupCompanyEvidenceStatus,
) {
    override fun toString(): String = "CompanyCapabilitySummary(representativeLicenseStatus=$representativeLicenseStatus, value=[REDACTED])"
}
