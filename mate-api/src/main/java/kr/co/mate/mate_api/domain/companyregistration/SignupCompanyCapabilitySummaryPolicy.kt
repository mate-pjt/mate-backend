package kr.co.mate.mate_api.domain.companyregistration

import java.math.BigDecimal

/** 가입 화면에 표시할 하나의 시공능력 금액과 전체 대표면허 상태를 서로 독립적으로 계산한다. */
object SignupCompanyCapabilitySummaryPolicy {
    /** 대표면허 금액을 우선하되 같은 그룹에서는 큰 금액과 원본 순서로 하나를 고른다. */
    fun summarize(candidates: List<SignupCompanyCapabilityCandidate>): SignupCompanyCapabilitySummary {
        val displayable = candidates.filter { it.amountKrw != null || it.representativeLicense != null }
        val selectedAmount =
            displayable
                .filter { it.amountKrw != null }
                .sortedWith(
                    compareByDescending<SignupCompanyCapabilityCandidate> { it.representativeLicense == true }
                        .thenByDescending { it.amountKrw }
                        .thenBy { it.sourceRowNumber },
                ).firstOrNull()
                ?.amountKrw
        return SignupCompanyCapabilitySummary(
            amountKrw = selectedAmount,
            representativeLicenseStatus = representativeStatus(candidates),
        )
    }

    private fun representativeStatus(candidates: List<SignupCompanyCapabilityCandidate>): SignupCompanyEvidenceStatus {
        val values = candidates.map(SignupCompanyCapabilityCandidate::representativeLicense)
        return when {
            values.any { it == true } -> SignupCompanyEvidenceStatus.YES
            values.isNotEmpty() && values.all { it == false } -> SignupCompanyEvidenceStatus.NO
            else -> SignupCompanyEvidenceStatus.UNKNOWN
        }
    }
}

/** G2B 보고서 한 행에서 단일 가입 카드 선택에 필요한 값만 담는다. */
data class SignupCompanyCapabilityCandidate(
    val sourceRowNumber: Int,
    val amountKrw: BigDecimal?,
    val representativeLicense: Boolean?,
) {
    init {
        require(sourceRowNumber > 0) { "Capability source row number must be positive" }
        require(amountKrw == null || amountKrw.signum() >= 0) { "Capability amount must not be negative" }
    }
}

/** 선택한 금액과 모든 표시 가능 행에서 집계한 대표면허 상태다. */
data class SignupCompanyCapabilitySummary(
    val amountKrw: BigDecimal?,
    val representativeLicenseStatus: SignupCompanyEvidenceStatus,
)

/** 공개 자료가 긍정·부정·미확인 중 무엇을 실제로 뒷받침하는지 나타낸다. */
enum class SignupCompanyEvidenceStatus {
    YES,
    NO,
    UNKNOWN,
}
