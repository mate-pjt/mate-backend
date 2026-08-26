package kr.co.mate.mate_api.domain.companymembership.entity

import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName

/** 사용자가 제출한 대표자 여부와 직급 선택을 하나의 유효한 소속 신청 값으로 만든다. */
class CompanyMembershipRequestDraft private constructor(
    val requestedRepresentative: Boolean,
    val requestedPositionId: Long?,
    val proposedPositionName: String?,
    val message: String?,
) {
    companion object {
        /** 대표자는 직급을 받지 않고, 일반 구성원은 기존 직급과 새 직급 제안 중 하나만 받는다. */
        fun create(
            requestedRepresentative: Boolean,
            requestedPositionId: Long?,
            proposedPositionName: String?,
            message: String?,
        ): CompanyMembershipRequestDraft {
            val normalizedMessage = message?.trim()?.takeIf(String::isNotEmpty)
            require(normalizedMessage == null || normalizedMessage.length <= 500) {
                "Membership request message exceeds 500 characters"
            }
            if (requestedRepresentative) {
                require(requestedPositionId == null && proposedPositionName == null) {
                    "Representative request cannot select a position"
                }
                return CompanyMembershipRequestDraft(true, null, null, normalizedMessage)
            }

            require((requestedPositionId == null) != (proposedPositionName == null)) {
                "Normal membership request requires exactly one position choice"
            }
            requestedPositionId?.let { require(it > 0L) { "Requested position ID must be positive" } }
            val normalizedPositionName = proposedPositionName?.let { CompanyPositionName.custom(it).value }
            return CompanyMembershipRequestDraft(false, requestedPositionId, normalizedPositionName, normalizedMessage)
        }
    }
}
