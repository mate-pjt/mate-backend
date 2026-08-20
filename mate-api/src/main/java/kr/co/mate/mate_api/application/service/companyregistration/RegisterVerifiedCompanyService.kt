package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisteredCompanyResult
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterVerifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationProposalErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** 사용자 확인 payload를 정규화하고 원자 회사 등록 persistence transaction에 위임한다. */
@Service
class RegisterVerifiedCompanyService(
    private val persistencePort: CompanyRegistrationPersistencePort,
    private val digester: CompanyOnboardingRequestDigester,
) : RegisterVerifiedCompanyUseCase {
    override fun register(command: RegisterVerifiedCompanyCommand): RegisteredCompanyResult {
        val proposalId = CompanyRegistrationProposalId(command.proposalId)
        val revision = normalizedRevision(command.proposalRevision)
        val profile = normalizedProfile(command)
        val industryCode = normalizedIndustryCode(command.primaryIndustryCode)
        val digest =
            digester.digestRegistration(
                proposalId,
                revision,
                command.documentId,
                command.versionId,
                profile,
                industryCode,
                command.preferredBidNoticeAmountRange,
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
                        confirmedProfile = profile,
                        requestedPrimaryIndustryCode = industryCode,
                        preferredBidNoticeAmountRange = command.preferredBidNoticeAmountRange,
                    ),
                )
        ) {
            is CompanyRegistrationPersistenceOutcome.Registered ->
                RegisteredCompanyResult(
                    companyId = outcome.companyId,
                    membershipId = outcome.membershipId,
                    role = CompanyRole.ADMIN,
                    documentStatus = CompanyDocumentVersionStatus.VERIFIED,
                )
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
            CompanyRegistrationPersistenceOutcome.BusinessAlreadyVerified ->
                fail(AccountBusinessConnectionErrorCode.COMPANY_ALREADY_VERIFIED)
            CompanyRegistrationPersistenceOutcome.ActiveConnectionBusinessNumberConflict ->
                fail(AccountBusinessConnectionErrorCode.CONNECTION_CONFLICT)
            CompanyRegistrationPersistenceOutcome.PrimaryIndustryMismatch ->
                fail(CompanyRegistrationErrorCode.PRIMARY_INDUSTRY_MISMATCH)
            CompanyRegistrationPersistenceOutcome.PrimaryIndustryNotActive ->
                fail(CompanyRegistrationErrorCode.PRIMARY_INDUSTRY_NOT_AVAILABLE)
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

    private fun normalizedProfile(command: RegisterVerifiedCompanyCommand): CompanyRegistrationConfirmedProfile =
        try {
            CompanyRegistrationConfirmedProfile(
                command.companyName,
                command.baseAddress,
                command.detailAddress,
                command.telephoneNumber,
            )
        } catch (_: IllegalArgumentException) {
            invalidInput()
        }

    private fun normalizedIndustryCode(value: String): CompanyRegistrationPrimaryIndustryCode =
        try {
            CompanyRegistrationPrimaryIndustryCode.of(value)
        } catch (_: IllegalArgumentException) {
            invalidInput()
        }

    private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)

    private fun fail(errorCode: kr.co.mate.mate_api.global.exception.ErrorCode): Nothing = throw MateException(errorCode)
}
