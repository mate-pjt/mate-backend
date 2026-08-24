package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companyregistration.CompanyOnboardingRequestDigest
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import java.util.UUID

/** 공식 검증 제안을 company와 최초 ADMIN으로 확정하는 단일 persistence transaction 경계다. */
interface CompanyRegistrationPersistencePort {
    /**
     * 모든 구현은 `account → proposal/document → business_identity` 순서로 row를 잠근다.
     * Account 선잠금으로 membership/number-only connection 경쟁을 직렬화하고, identity가 이미 VERIFIED면
     * 기존 회사 식별자를 반환하지 않는다. identity 잠금 뒤 request 업종 code를 잠금 조회해 active이고
     * soft-delete되지 않았는지 확인하며, 현재 유효한 나라장터 primary가 있으면 같은 code인지 대조한다.
     * uploader의 ACTIVE number-only connection이 공식 검증 사업자번호와 다르면 어떤 connection도 변경하지 않고
     * `ActiveConnectionBusinessNumberConflict`를 반환한다.
     * CLAIMED/CLEARED connection 이력은 보존하므로 해당 filter context를 명시적으로 삭제하고 enrichment job을
     * CANCELLED로 전환한다. 외부 API 호출은 이 transaction 안에서 수행하지 않는다.
     */
    fun register(command: RegisterVerifiedCompanyPersistenceCommand): CompanyRegistrationPersistenceOutcome
}

/** 사용자 확인 profile·희망 공고 금액대와 수정 불가능 proposal 식별자를 분리한 회사 등록 입력이다. */
data class RegisterVerifiedCompanyPersistenceCommand(
    val accountId: Long,
    val idempotencyKey: UUID,
    val requestDigest: CompanyOnboardingRequestDigest,
    val proposalId: CompanyRegistrationProposalId,
    val proposalRevision: CompanyRegistrationProposalRevision,
    val documentId: UUID,
    val versionId: UUID,
    val confirmedProfile: CompanyRegistrationConfirmedProfile,
    val requestedPrimaryIndustryCode: CompanyRegistrationPrimaryIndustryCode,
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
    val positionSelection: CompanyRegistrationPositionSelection,
) {
    init {
        require(accountId > 0L) { "Company registration account ID must be positive" }
    }

    override fun toString(): String =
        "RegisterVerifiedCompanyPersistenceCommand(accountId=$accountId, idempotencyKey=$idempotencyKey, " +
            "proposalId=$proposalId, documentId=$documentId, versionId=$versionId, request=[REDACTED])"
}

/** 회사 등록 성공 replay와 안전한 충돌을 기존 회사 정보 노출 없이 구분한다. */
sealed interface CompanyRegistrationPersistenceOutcome {
    data class Registered(
        val companyId: Long,
        val membershipId: Long,
        val replayed: Boolean,
        val positionId: Long,
        val positionName: String,
        val representative: Boolean,
    ) : CompanyRegistrationPersistenceOutcome

    data object NotFound : CompanyRegistrationPersistenceOutcome

    data object AccountNotActive : CompanyRegistrationPersistenceOutcome

    data object ProposalNotReady : CompanyRegistrationPersistenceOutcome

    data object ProposalRevisionConflict : CompanyRegistrationPersistenceOutcome

    data object SignupEnrichmentNotReady : CompanyRegistrationPersistenceOutcome

    data object AccountAlreadyHasCompany : CompanyRegistrationPersistenceOutcome

    data object BusinessAlreadyVerified : CompanyRegistrationPersistenceOutcome

    data object ActiveConnectionBusinessNumberConflict : CompanyRegistrationPersistenceOutcome

    data object PrimaryIndustryMismatch : CompanyRegistrationPersistenceOutcome

    data object PrimaryIndustryNotActive : CompanyRegistrationPersistenceOutcome

    data object IdempotencyConflict : CompanyRegistrationPersistenceOutcome

    data object StateConflict : CompanyRegistrationPersistenceOutcome
}
