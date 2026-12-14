package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisteredUnverifiedCompanyResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessVerificationPort
import kr.co.mate.mate_api.application.port.out.companyregistration.MissingSignupBusinessStatusWritePort
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterUnverifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegionSource
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegionSourceQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.findSignupBusinessStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationIndustries
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationErrorCode
import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionOperations

/** 대표자·직급 입력을 확인하고 미인증 등록 DB 작업에 위임한다. */
@Service
class RegisterUnverifiedCompanyService(
    private val persistencePort: UnverifiedCompanyRegistrationPersistencePort,
    private val digester: CompanyOnboardingRequestDigester,
    private val regionSourceQueryPort: UnverifiedCompanyRegionSourceQueryPort,
    private val regionResolver: CompanyAddressRegionResolver,
    private val manualProfileWriter: CompanyRegistrationManualProfileWriter,
    private val ntsPort: NtsBusinessVerificationPort,
    private val statusWriter: MissingSignupBusinessStatusWritePort,
    private val transactions: TransactionOperations,
) : RegisterUnverifiedCompanyUseCase {
    private val roleResolver = CompanyRoleResolver()

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    override fun register(command: RegisterUnverifiedCompanyCommand): RegisteredUnverifiedCompanyResult {
        val positionSelection = normalizedPositionSelection(command)
        val industries = CompanyRegistrationIndustries.of(command.primaryIndustryCode, command.industryCodes)
        // 국세청 호출은 회사 등록 트랜잭션을 열기 전에 마치고, 확인된 폐업은 등록 실패와 무관하게 보존한다.
        val regionSource = checkedRegionSource(command)
        if (regionSource.businessClosed) fail(CompanyRegistrationErrorCode.BUSINESS_CLOSED)
        return checkNotNull(transactions.execute { registerCompany(command, positionSelection, regionSource, industries) })
    }

    /** 기존 활성 연결에서 확인하지 못한 상태만 조회한다. 다른 요청이 먼저 저장하거나 등록했다면 최신 상태를 사용한다. */
    private fun checkedRegionSource(command: RegisterUnverifiedCompanyCommand): UnverifiedCompanyRegionSource {
        fun current() =
            regionSourceQueryPort.find(command.accountId, command.connectionId)
                ?: fail(CompanyRegistrationErrorCode.SIGNUP_PROFILE_NOT_READY)

        val source = current()
        val target = source.statusCheck ?: return source
        val status = ntsPort.findSignupBusinessStatus(target.businessNumber) ?: return source
        if (!statusWriter.saveIfCurrent(target, status)) {
            return current().takeIf { it.statusCheck == null } ?: fail(CompanyRegistrationErrorCode.SIGNUP_PROFILE_NOT_READY)
        }
        if (status == NtsBusinessStatus.CLOSED) fail(CompanyRegistrationErrorCode.BUSINESS_CLOSED)
        return source
    }

    /** 회사와 최초 소속, 수기 정보를 한 트랜잭션에 저장한다. DB 잠금 뒤에도 연결 상태와 폐업 여부를 확인한다. */
    private fun registerCompany(
        command: RegisterUnverifiedCompanyCommand,
        positionSelection: CompanyRegistrationPositionSelection,
        regionSource: UnverifiedCompanyRegionSource,
        industries: CompanyRegistrationIndustries?,
    ): RegisteredUnverifiedCompanyResult {
        val observedAt = regionSource.observedAt ?: fail(CompanyRegistrationErrorCode.SIGNUP_PROFILE_NOT_READY)
        val regionId = regionResolver.resolve(regionSource.baseAddress)
        val digest =
            digester.digestUnverifiedRegistration(
                command.connectionId,
                command.preferredBidNoticeAmountRange,
                positionSelection,
                command.manualProfile,
                industries,
            )
        val outcome =
            persistencePort.register(
                RegisterUnverifiedCompanyPersistenceCommand(
                    accountId = command.accountId,
                    idempotencyKey = command.idempotencyKey,
                    requestDigest = digest,
                    connectionId = command.connectionId,
                    expectedProfileObservedAt = observedAt,
                    regionId = regionId,
                    preferredBidNoticeAmountRange = command.preferredBidNoticeAmountRange,
                    positionSelection = positionSelection,
                    industries = industries,
                    manualCapabilityIndustryId = command.manualProfile?.constructionCapability?.industryId,
                ),
            )
        return when (outcome) {
            is UnverifiedCompanyRegistrationPersistenceOutcome.Registered -> {
                // 같은 key 재요청은 첫 요청에서 이미 저장했으므로 수기 값을 다시 쓰지 않는다.
                if (!outcome.replayed) {
                    command.manualProfile?.let { manualProfileWriter.write(command.accountId, outcome.companyId, it) }
                }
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
            }
            UnverifiedCompanyRegistrationPersistenceOutcome.NotFound ->
                fail(AccountBusinessConnectionErrorCode.NOT_FOUND)
            UnverifiedCompanyRegistrationPersistenceOutcome.AccountNotActive ->
                fail(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
            UnverifiedCompanyRegistrationPersistenceOutcome.AccountAlreadyHasCompany ->
                fail(AccountBusinessConnectionErrorCode.ACCOUNT_ALREADY_HAS_COMPANY)
            UnverifiedCompanyRegistrationPersistenceOutcome.CompanyAlreadyExists ->
                fail(CompanyRegistrationErrorCode.COMPANY_ALREADY_EXISTS)
            UnverifiedCompanyRegistrationPersistenceOutcome.BusinessClosed ->
                fail(CompanyRegistrationErrorCode.BUSINESS_CLOSED)
            UnverifiedCompanyRegistrationPersistenceOutcome.PrimaryIndustryNotActive ->
                fail(CompanyRegistrationErrorCode.PRIMARY_INDUSTRY_NOT_AVAILABLE)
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
