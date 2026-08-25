package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisteredUnverifiedCompanyResult
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterUnverifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistencePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationErrorCode
import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** 대표자·직급 입력을 확인하고 미인증 등록 DB 작업에 위임한다. */
@Service
class RegisterUnverifiedCompanyService(
    private val persistencePort: UnverifiedCompanyRegistrationPersistencePort,
    private val digester: CompanyOnboardingRequestDigester,
) : RegisterUnverifiedCompanyUseCase {
    private val roleResolver = CompanyRoleResolver()

    override fun register(command: RegisterUnverifiedCompanyCommand): RegisteredUnverifiedCompanyResult {
        val positionSelection = normalizedPositionSelection(command)
        val digest =
            digester.digestUnverifiedRegistration(
                command.connectionId,
                command.preferredBidNoticeAmountRange,
                positionSelection,
            )
        val outcome =
            persistencePort.register(
                RegisterUnverifiedCompanyPersistenceCommand(
                    accountId = command.accountId,
                    idempotencyKey = command.idempotencyKey,
                    requestDigest = digest,
                    connectionId = command.connectionId,
                    preferredBidNoticeAmountRange = command.preferredBidNoticeAmountRange,
                    positionSelection = positionSelection,
                ),
            )
        return when (outcome) {
            is UnverifiedCompanyRegistrationPersistenceOutcome.Registered ->
                RegisteredUnverifiedCompanyResult(
                    companyId = outcome.companyId,
                    membershipId = outcome.membershipId,
                    role =
                        roleResolver.resolve(
                            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                        ),
                    verificationStatus = CompanyVerificationStatus.UNVERIFIED,
                    positionId = outcome.positionId,
                    positionName = outcome.positionName,
                    representative = outcome.representative,
                )
            UnverifiedCompanyRegistrationPersistenceOutcome.NotFound ->
                fail(AccountBusinessConnectionErrorCode.NOT_FOUND)
            UnverifiedCompanyRegistrationPersistenceOutcome.AccountNotActive ->
                fail(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
            UnverifiedCompanyRegistrationPersistenceOutcome.AccountAlreadyHasCompany ->
                fail(AccountBusinessConnectionErrorCode.ACCOUNT_ALREADY_HAS_COMPANY)
            UnverifiedCompanyRegistrationPersistenceOutcome.CompanyAlreadyExists ->
                fail(CompanyRegistrationErrorCode.COMPANY_ALREADY_EXISTS)
            UnverifiedCompanyRegistrationPersistenceOutcome.SignupProfileNotReady,
            UnverifiedCompanyRegistrationPersistenceOutcome.StateConflict,
            -> fail(CompanyRegistrationErrorCode.SIGNUP_PROFILE_NOT_READY)
            UnverifiedCompanyRegistrationPersistenceOutcome.IdempotencyConflict ->
                fail(CompanyRegistrationErrorCode.IDEMPOTENCY_CONFLICT)
        }
    }

    private fun normalizedPositionSelection(command: RegisterUnverifiedCompanyCommand): CompanyRegistrationPositionSelection =
        try {
            if (command.representative) {
                if (command.positionName != null) invalidInput()
                CompanyRegistrationPositionSelection(true, CompanyPositionName.representative())
            } else {
                CompanyRegistrationPositionSelection(false, CompanyPositionName.custom(command.positionName ?: invalidInput()))
            }
        } catch (_: IllegalArgumentException) {
            invalidInput()
        }

    private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)

    private fun fail(errorCode: ErrorCode): Nothing = throw MateException(errorCode)
}
