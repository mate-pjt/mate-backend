package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseSummary
import kr.co.mate.mate_api.domain.companyregistration.CompanyOnboardingRequestDigest
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationMode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import java.time.OffsetDateTime
import java.util.UUID

/** 공식 검증 제안으로 새 회사를 만들거나 기존 미인증 회사를 인증하는 단일 DB 작업 경계다. */
interface CompanyRegistrationPersistencePort {
    /**
     * 구현은 `account → business identity → company/membership → proposal/document → connection → run/steps`
     * 순서로 잠근다. 미인증 회사 인증은 같은 사업자번호의 ACTIVE 소속과 문서관리 권한을 잠금 안에서 다시
     * 확인하며, 기존 회사 식별자와 구성원 정보를 유지한다. 외부 API는 이 DB 작업 안에서 호출하지 않는다.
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
    /** 사용자 확인 주소가 현재 지역 마스터에서 하나로 확정된 경우의 지역 ID다. */
    val regionId: Long?,
    val requestedPrimaryIndustryCode: CompanyRegistrationPrimaryIndustryCode,
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
    val positionSelection: CompanyRegistrationPositionSelection,
    val conflictChoice: CompanyRegistrationConflictChoice? = null,
    /** 서로 다른 회사를 유지하는 선택에만 사용하며 application의 주입 시계로 계산한 7일 기한이다. */
    val conflictProtectionDueAt: OffsetDateTime? = null,
) {
    init {
        require(accountId > 0L) { "Company registration account ID must be positive" }
        require(regionId == null || regionId > 0L) { "Company registration region ID must be positive" }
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
        val permissions: CompanyPermissionSet,
        val registrationMode: CompanyRegistrationMode,
        val conflict: CompanyMergeCaseSummary? = null,
    ) : CompanyRegistrationPersistenceOutcome

    data object NotFound : CompanyRegistrationPersistenceOutcome

    data object AccountNotActive : CompanyRegistrationPersistenceOutcome

    data object ProposalNotReady : CompanyRegistrationPersistenceOutcome

    data object ProposalRevisionConflict : CompanyRegistrationPersistenceOutcome

    data object SignupEnrichmentNotReady : CompanyRegistrationPersistenceOutcome

    data object AccountAlreadyHasCompany : CompanyRegistrationPersistenceOutcome

    data object VerificationPermissionDenied : CompanyRegistrationPersistenceOutcome

    data object ConflictChoiceRequired : CompanyRegistrationPersistenceOutcome

    data object ConflictChoiceNotAllowed : CompanyRegistrationPersistenceOutcome

    data object BusinessAlreadyVerified : CompanyRegistrationPersistenceOutcome

    data object ActiveConnectionBusinessNumberConflict : CompanyRegistrationPersistenceOutcome

    data object PrimaryIndustryMismatch : CompanyRegistrationPersistenceOutcome

    data object PrimaryIndustryNotActive : CompanyRegistrationPersistenceOutcome

    data object IdempotencyConflict : CompanyRegistrationPersistenceOutcome

    data object StateConflict : CompanyRegistrationPersistenceOutcome
}
