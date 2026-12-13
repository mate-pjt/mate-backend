package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisteredCompanyResult
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterVerifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProtectionDeadlinePolicy
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationIndustries
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPosition
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationProposalErrorCode
import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 증명서 밖의 보강정보·선택 payload를 정규화하고 원자 회사 등록 persistence transaction에 위임한다. */
@Service
class RegisterVerifiedCompanyService(
    private val persistencePort: CompanyRegistrationPersistencePort,
    private val digester: CompanyOnboardingRequestDigester,
    private val clock: Clock,
    private val manualProfileWriter: CompanyRegistrationManualProfileWriter,
) : RegisterVerifiedCompanyUseCase {
    private val roleResolver = CompanyRoleResolver()
    private val protectionDeadlinePolicy = CompanyMergeProtectionDeadlinePolicy()

    // 등록 저장(내부 jOOQ transaction은 savepoint가 된다)과 수기 값 저장을 한 transaction으로 묶는다.
    @Transactional
    override fun register(command: RegisterVerifiedCompanyCommand): RegisteredCompanyResult {
        val proposalId = CompanyRegistrationProposalId(command.proposalId)
        val revision = normalizedRevision(command.proposalRevision)
        val telephoneNumber = normalizedTelephoneNumber(command.telephoneNumber)
        val industryCode = normalizedIndustryCode(command.primaryIndustryCode)
        val positionSelection = normalizedPositionSelection(command)
        val industries = command.industryCodes?.let { CompanyRegistrationIndustries.of(industryCode.value, it) }
        val digest =
            digester.digestRegistration(
                proposalId,
                revision,
                command.documentId,
                command.versionId,
                telephoneNumber,
                industryCode,
                command.preferredBidNoticeAmountRange,
                positionSelection,
                command.conflictChoice,
                command.businessNumberCorrectionChoice,
                command.manualProfile,
                industries,
            )
        return when (
            val outcome =
                persistencePort.register(
                    RegisterVerifiedCompanyPersistenceCommand(
                        accountId = command.accountId,
                        idempotencyKey = command.idempotencyKey,
                        requestDigest = digest,
                        proposalId = proposalId,
                        proposalRevision = revision,
                        documentId = command.documentId,
                        versionId = command.versionId,
                        telephoneNumber = telephoneNumber,
                        requestedPrimaryIndustryCode = industryCode,
                        preferredBidNoticeAmountRange = command.preferredBidNoticeAmountRange,
                        positionSelection = positionSelection,
                        conflictChoice = command.conflictChoice,
                        businessNumberCorrectionChoice = command.businessNumberCorrectionChoice,
                        conflictProtectionDueAt =
                            command.conflictChoice
                                ?.let { protectionDeadlinePolicy.calculate(OffsetDateTime.now(clock)) },
                        manualProfileIncluded = command.manualProfile != null,
                        manualCapabilityIndustryId = command.manualProfile?.constructionCapability?.industryId,
                        industries = industries,
                    ),
                )
        ) {
            is CompanyRegistrationPersistenceOutcome.Registered -> {
                // 같은 key 재요청은 첫 요청에서 이미 저장했으므로 수기 값을 다시 쓰지 않는다.
                if (!outcome.replayed) {
                    command.manualProfile?.let { manualProfileWriter.write(command.accountId, outcome.companyId, it) }
                }
                RegisteredCompanyResult(
                    companyId = outcome.companyId,
                    membershipId = outcome.membershipId,
                    role =
                        roleResolver.resolve(outcome.permissions),
                    documentStatus = CompanyDocumentVersionStatus.VERIFIED,
                    positionId = outcome.positionId,
                    positionName = outcome.positionName,
                    representative = outcome.representative,
                    verificationStatus = CompanyVerificationStatus.VERIFIED,
                    registrationMode = outcome.registrationMode,
                    conflict = outcome.conflict,
                )
            }
            CompanyRegistrationPersistenceOutcome.NotFound -> fail(CompanyRegistrationProposalErrorCode.NOT_FOUND)
            CompanyRegistrationPersistenceOutcome.AccountNotActive ->
                fail(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
            CompanyRegistrationPersistenceOutcome.ProposalNotReady,
            CompanyRegistrationPersistenceOutcome.ProposalRevisionConflict,
            CompanyRegistrationPersistenceOutcome.SignupEnrichmentNotReady,
            CompanyRegistrationPersistenceOutcome.StateConflict,
            -> fail(CompanyRegistrationProposalErrorCode.NOT_READY)
            CompanyRegistrationPersistenceOutcome.AccountAlreadyHasCompany ->
                fail(AccountBusinessConnectionErrorCode.ACCOUNT_ALREADY_HAS_COMPANY)
            CompanyRegistrationPersistenceOutcome.VerificationPermissionDenied ->
                fail(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
            CompanyRegistrationPersistenceOutcome.ConflictChoiceRequired ->
                fail(CompanyMergeErrorCode.CONFLICT_CHOICE_REQUIRED)
            CompanyRegistrationPersistenceOutcome.ConflictChoiceNotAllowed ->
                fail(CompanyMergeErrorCode.CONFLICT_CHOICE_NOT_ALLOWED)
            CompanyRegistrationPersistenceOutcome.RegistrationChoicesMutuallyExclusive ->
                fail(CompanyRegistrationErrorCode.REGISTRATION_CHOICES_MUTUALLY_EXCLUSIVE)
            CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionChoiceRequired ->
                fail(CompanyRegistrationErrorCode.BUSINESS_NUMBER_CORRECTION_CHOICE_REQUIRED)
            CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionChoiceNotAllowed ->
                fail(CompanyRegistrationErrorCode.BUSINESS_NUMBER_CORRECTION_CHOICE_NOT_ALLOWED)
            CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionConflict ->
                fail(CompanyRegistrationErrorCode.BUSINESS_NUMBER_CORRECTION_CONFLICT)
            CompanyRegistrationPersistenceOutcome.BusinessAlreadyVerified ->
                fail(AccountBusinessConnectionErrorCode.COMPANY_ALREADY_VERIFIED)
            CompanyRegistrationPersistenceOutcome.ActiveConnectionBusinessNumberConflict ->
                fail(AccountBusinessConnectionErrorCode.CONNECTION_CONFLICT)
            CompanyRegistrationPersistenceOutcome.PrimaryIndustryMismatch ->
                fail(CompanyRegistrationErrorCode.PRIMARY_INDUSTRY_MISMATCH)
            CompanyRegistrationPersistenceOutcome.PrimaryIndustryNotActive ->
                fail(CompanyRegistrationErrorCode.PRIMARY_INDUSTRY_NOT_AVAILABLE)
            CompanyRegistrationPersistenceOutcome.IndustryLimitExceeded ->
                fail(CompanyRegistrationErrorCode.INDUSTRY_LIMIT_EXCEEDED)
            CompanyRegistrationPersistenceOutcome.IdempotencyConflict ->
                fail(CompanyRegistrationErrorCode.IDEMPOTENCY_CONFLICT)
        }
    }

    private fun normalizedRevision(value: Int): CompanyRegistrationProposalRevision =
        try {
            CompanyRegistrationProposalRevision(value)
        } catch (_: IllegalArgumentException) {
            invalidInput()
        }

    private fun normalizedTelephoneNumber(value: String?): String? =
        value?.trim()?.takeIf(String::isNotEmpty)?.also {
            if (it.length > 30) invalidInput()
        }

    private fun normalizedIndustryCode(value: String): CompanyRegistrationPrimaryIndustryCode =
        try {
            CompanyRegistrationPrimaryIndustryCode.of(value)
        } catch (_: IllegalArgumentException) {
            invalidInput()
        }

    private fun normalizedPositionSelection(command: RegisterVerifiedCompanyCommand): CompanyRegistrationPosition {
        command.verifyCurrentCompanyId?.let { companyId ->
            if (
                companyId <= 0L ||
                command.conflictChoice != CompanyRegistrationConflictChoice.REUSE_EXISTING ||
                command.businessNumberCorrectionChoice != null ||
                command.representative != null ||
                command.positionName != null
            ) {
                invalidInput()
            }
            return CompanyRegistrationPosition.KeepCurrent(companyId)
        }

        return try {
            if (command.representative ?: invalidInput()) {
                if (command.positionName != null) invalidInput()
                CompanyRegistrationPositionSelection(true, CompanyPositionName.representative())
            } else {
                CompanyRegistrationPositionSelection(false, CompanyPositionName.custom(command.positionName ?: invalidInput()))
            }
        } catch (_: IllegalArgumentException) {
            invalidInput()
        }
    }

    private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)

    private fun fail(errorCode: ErrorCode): Nothing = throw MateException(errorCode)
}
