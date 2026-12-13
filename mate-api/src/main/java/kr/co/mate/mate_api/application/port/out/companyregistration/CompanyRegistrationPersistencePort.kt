package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseSummary
import kr.co.mate.mate_api.domain.companyregistration.CompanyOnboardingRequestDigest
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationIndustries
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationMode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPosition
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
     * 확인하며, 기존 회사 식별자와 구성원 정보를 유지한다. 현재 회사 인증을 명시하면 대상 회사가
     * 소속과 일치해야 한다. 외부인은 별도 인증 회사와 소속을 만들고 REUSE_EXISTING이면 기존 회사에
     * 제안과 알림까지 원자적으로 저장한다. 외부 API는 여기서 호출하지 않는다.
     *
     * @param command 공식 제안 식별자, actor, 사용자 선택과 외부 회사 생성의 보호 기한
     * @return 생성·자기 회사 인증 결과 또는 전체 rollback된 업무 충돌. 같은 idempotency 요청은 기존 결과다.
     */
    fun register(command: RegisterVerifiedCompanyPersistenceCommand): CompanyRegistrationPersistenceOutcome
}

/** 증명서 밖의 보강정보·사용자 선택값과 수정 불가능 proposal 식별자를 분리한 회사 등록 입력이다. */
data class RegisterVerifiedCompanyPersistenceCommand(
    val accountId: Long,
    val idempotencyKey: UUID,
    val requestDigest: CompanyOnboardingRequestDigest,
    val proposalId: CompanyRegistrationProposalId,
    val proposalRevision: CompanyRegistrationProposalRevision,
    val documentId: UUID,
    val versionId: UUID,
    val telephoneNumber: String?,
    val requestedPrimaryIndustryCode: CompanyRegistrationPrimaryIndustryCode,
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
    val positionSelection: CompanyRegistrationPosition,
    val conflictChoice: CompanyRegistrationConflictChoice? = null,
    /** 현재 미인증 회사 번호를 증명서에서 확인한 번호로 바로잡겠다는 선택이다. */
    val businessNumberCorrectionChoice: CompanyRegistrationBusinessNumberCorrectionChoice? = null,
    /** 외부인의 두 충돌 선택에서 사용하며 자기 회사 인증에서는 무시하는 application의 주입 시계로 계산한 7일 기한이다. */
    val conflictProtectionDueAt: OffsetDateTime? = null,
    /** 수기 실적·인증 값이 함께 온 요청이다. 이 경우 수기 값이 없던 rollout 이전 digest로 재요청을 맞추지 않는다. */
    val manualProfileIncluded: Boolean = false,
    /** 수기 시공능력평가 업종 ID다. 주력 업종과 함께 ID 순서로 먼저 잠가 교차 등록 사이의 교착을 막는다. */
    val manualCapabilityIndustryId: Long? = null,
    val industries: CompanyRegistrationIndustries? = null,
) {
    init {
        require(accountId > 0L) { "Company registration account ID must be positive" }
        require(telephoneNumber == null || telephoneNumber.length <= 30) {
            "Company registration telephone number exceeds storage limit"
        }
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

    data object RegistrationChoicesMutuallyExclusive : CompanyRegistrationPersistenceOutcome

    data object BusinessNumberCorrectionChoiceRequired : CompanyRegistrationPersistenceOutcome

    data object BusinessNumberCorrectionChoiceNotAllowed : CompanyRegistrationPersistenceOutcome

    data object BusinessNumberCorrectionConflict : CompanyRegistrationPersistenceOutcome

    data object BusinessAlreadyVerified : CompanyRegistrationPersistenceOutcome

    data object ActiveConnectionBusinessNumberConflict : CompanyRegistrationPersistenceOutcome

    data object PrimaryIndustryMismatch : CompanyRegistrationPersistenceOutcome

    data object PrimaryIndustryNotActive : CompanyRegistrationPersistenceOutcome

    data object IndustryLimitExceeded : CompanyRegistrationPersistenceOutcome

    data object IdempotencyConflict : CompanyRegistrationPersistenceOutcome

    data object StateConflict : CompanyRegistrationPersistenceOutcome
}
