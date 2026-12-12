package kr.co.mate.mate_api.domain.companyregistration

import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import java.math.BigDecimal

/**
 * 가입 중 직접 입력한 시공능력평가·대표 면허·공공 인증 값이다.
 * 회사 등록과 같은 transaction에서 기존 수기 저장 규칙으로 저장하며, 값 검증도 그 규칙이 맡는다.
 * 문자열 표현에서는 금액과 인증 값을 숨긴다.
 *
 * @property constructionCapability 직접 입력한 시공능력평가 한 건. null이면 평가액을 저장하지 않는다.
 * @property representativeLicense 시공능력평가액 없이 별도로 답한 대표 면허 보유 여부. 미응답은 null이다.
 * @property publicCertifications 직접 입력한 인증 종류별 값. true=YES, false=NO, null=UNKNOWN이며 넣은 종류만 저장한다.
 */
data class CompanyRegistrationManualProfile(
    val constructionCapability: CompanyRegistrationManualCapability?,
    val publicCertifications: Map<ProcurementCompanyCertificationType, Boolean?>,
    val representativeLicense: Boolean? = null,
) {
    /**
     * 같은 멱등 key의 재요청이 같은 수기 값인지 비교할 문자열 목록을 만든다.
     * 금액은 표기(1.5E9와 1500000000)와 무관하게 같은 값이면 같은 문자열이 되고, 인증은 종류 순서로 정렬한다.
     *
     * @return 등록 요청 digest 뒤에 덧붙일 고정 순서의 값 목록
     */
    fun digestValues(): List<String?> =
        buildList {
            add(DIGEST_MARKER)
            val capability = constructionCapability
            if (capability == null) {
                add(null)
            } else {
                add(capability.industryId.toString())
                add(capability.assessmentSubjectName)
                add(capability.amountKrw.stripTrailingZeros().toPlainString())
                add(capability.assessmentYear?.toString())
                add(capability.representativeLicense?.toString())
            }
            // 미응답은 기존 요청과 같은 digest를 유지하고, 명시적인 미보유(false)는 별도 답변으로 비교한다.
            representativeLicense?.let {
                add("representative-license")
                add(it.toString())
            }
            publicCertifications.toSortedMap().forEach { (type, value) ->
                add(type.name)
                add(value?.toString())
            }
        }

    override fun toString(): String = "CompanyRegistrationManualProfile(values=[REDACTED])"

    private companion object {
        const val DIGEST_MARKER = "manual-profile:v1"
    }
}

/** 가입 중 직접 입력한 시공능력평가 한 건이다. 수기 생성 API와 같은 값이며 문자열 표현에서 값을 숨긴다. */
data class CompanyRegistrationManualCapability(
    val industryId: Long,
    val assessmentSubjectName: String,
    val amountKrw: BigDecimal,
    val assessmentYear: Int?,
    val representativeLicense: Boolean?,
) {
    override fun toString(): String = "CompanyRegistrationManualCapability(industryId=$industryId, values=[REDACTED])"
}
