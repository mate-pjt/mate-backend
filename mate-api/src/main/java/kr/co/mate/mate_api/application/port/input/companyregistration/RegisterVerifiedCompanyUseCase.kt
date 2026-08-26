package kr.co.mate.mate_api.application.port.input.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseSummary
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationMode
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import java.util.UUID

/** 사용자가 확인한 profile과 공식 검증 proposal을 하나의 회사 등록으로 확정하는 입력 경계다. */
fun interface RegisterVerifiedCompanyUseCase {
    /** 공식 identity는 persistence가 proposal에서 읽고 request의 profile과 희망 공고 금액대는 사용자 확인값으로 사용한다. */
    fun register(command: RegisterVerifiedCompanyCommand): RegisteredCompanyResult
}

/** HTTP 요청의 회사 profile·희망 공고 금액대와 proposal 식별자를 application service로 전달한다. */
class RegisterVerifiedCompanyCommand(
    val accountId: Long,
    val idempotencyKey: UUID,
    val proposalId: UUID,
    val proposalRevision: Int,
    val documentId: UUID,
    val versionId: UUID,
    val companyName: String,
    val baseAddress: String?,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val primaryIndustryCode: String,
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
    val representative: Boolean,
    val positionName: String?,
    val conflictChoice: CompanyRegistrationConflictChoice? = null,
) {
    init {
        require(accountId > 0L) { "Company registration account ID must be positive" }
    }

    override fun toString(): String =
        "RegisterVerifiedCompanyCommand(accountId=$accountId, idempotencyKey=$idempotencyKey, " +
            "proposalId=$proposalId, documentId=$documentId, versionId=$versionId, request=[REDACTED])"
}

/** 새 인증 회사를 만들거나 기존 미인증 회사를 인증한 결과다. */
data class RegisteredCompanyResult(
    val companyId: Long,
    val membershipId: Long,
    val role: CompanyRole,
    val documentStatus: CompanyDocumentVersionStatus,
    val positionId: Long,
    val positionName: String,
    val representative: Boolean,
    val verificationStatus: CompanyVerificationStatus,
    val registrationMode: CompanyRegistrationMode,
    val conflict: CompanyMergeCaseSummary? = null,
)
