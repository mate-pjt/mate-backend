package kr.co.mate.mate_api.domain.companymembership.entity

import kr.co.mate.mate_api.domain.common.vo.Email

/** 초대 대상 입력을 정리하고 대표자와 일반 직급을 동시에 지정하지 못하게 검증한다. */
data class CompanyMembershipInvitationDraft private constructor(
    val email: Email,
    val displayName: String,
    val representative: Boolean,
    val positionId: Long?,
    val proposedPositionName: String?,
    val message: String?,
) {
    companion object {
        fun create(
            email: String,
            displayName: String?,
            representative: Boolean,
            positionId: Long?,
            proposedPositionName: String?,
            message: String?,
        ): CompanyMembershipInvitationDraft {
            val normalizedName =
                displayName?.trim()?.takeIf(String::isNotEmpty)
                    ?: throw IllegalArgumentException("Invitee display name is required")
            require(normalizedName.length <= 100 && normalizedName.none(Char::isISOControl))
            val normalizedPosition = proposedPositionName?.trim()?.takeIf(String::isNotEmpty)
            val normalizedMessage = message?.trim()?.takeIf(String::isNotEmpty)
            require(normalizedPosition == null || (normalizedPosition.length <= 30 && normalizedPosition.none(Char::isISOControl)))
            require(normalizedMessage == null || (normalizedMessage.length <= 500 && normalizedMessage.none(Char::isISOControl)))
            require(
                if (representative) {
                    positionId == null && normalizedPosition == null
                } else {
                    (positionId == null) != (normalizedPosition == null)
                },
            )
            return CompanyMembershipInvitationDraft(
                Email.of(email),
                normalizedName,
                representative,
                positionId,
                normalizedPosition,
                normalizedMessage,
            )
        }
    }
}
