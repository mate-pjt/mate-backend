package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.AccountBusinessConnectionPrimaryIndustryResult
import kr.co.mate.mate_api.application.port.input.companyregistration.AccountBusinessConnectionResult
import kr.co.mate.mate_api.application.port.input.companyregistration.ClearCurrentAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCurrentAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyPrimaryIndustryResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyProfileSource
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionClearOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionCreationOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionCurrentRecord
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.ClearAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CreateAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportQueryPort
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** ACTIVE Account의 번호-only 연결을 회사 membership과 분리해 생성·조회·해제한다. */
@Service
class AccountBusinessConnectionService(
    private val persistencePort: AccountBusinessConnectionPersistencePort,
    private val reportQueryPort: SignupCompanyProfileReportQueryPort,
    private val profileResultFactory: SignupCompanyProfileResultFactory,
    private val digester: CompanyOnboardingRequestDigester,
    private val clock: Clock,
) : CreateAccountBusinessConnectionUseCase,
    GetCurrentAccountBusinessConnectionUseCase,
    ClearCurrentAccountBusinessConnectionUseCase {
    override fun create(command: CreateAccountBusinessConnectionCommand): AccountBusinessConnectionResult {
        val businessNumber = BusinessNumber.of(command.rawBusinessNumber)
        val connectionId = UUID.randomUUID()
        val outcome =
            persistencePort.create(
                CreateAccountBusinessConnectionPersistenceCommand(
                    connectionId = connectionId,
                    enrichmentRunId = UUID.randomUUID(),
                    enrichmentStepIds = CompanyProfileEnrichmentPolicy.STEP_ORDER.associateWith { UUID.randomUUID() },
                    accountId = command.accountId,
                    businessNumber = businessNumber,
                    idempotencyKey = command.idempotencyKey,
                    requestDigest = digester.digestNumberOnly(businessNumber),
                    connectedAt = OffsetDateTime.now(clock),
                ),
            )
        return when (outcome) {
            is AccountBusinessConnectionCreationOutcome.Accepted -> outcome.current.toResult()
            AccountBusinessConnectionCreationOutcome.AccountNotActive -> throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
            AccountBusinessConnectionCreationOutcome.AccountAlreadyHasCompany ->
                throw MateException(AccountBusinessConnectionErrorCode.ACCOUNT_ALREADY_HAS_COMPANY)
            AccountBusinessConnectionCreationOutcome.BusinessAlreadyVerified ->
                throw MateException(AccountBusinessConnectionErrorCode.COMPANY_ALREADY_VERIFIED)
            AccountBusinessConnectionCreationOutcome.ActiveConnectionConflict ->
                throw MateException(AccountBusinessConnectionErrorCode.CONNECTION_CONFLICT)
            AccountBusinessConnectionCreationOutcome.IdempotencyConflict ->
                throw MateException(AccountBusinessConnectionErrorCode.IDEMPOTENCY_CONFLICT)
        }
    }

    override fun get(accountId: Long): AccountBusinessConnectionResult =
        persistencePort.findCurrent(accountId)?.toResult()
            ?: throw MateException(AccountBusinessConnectionErrorCode.NOT_FOUND)

    override fun clear(
        accountId: Long,
        expectedConnectionId: UUID?,
    ) {
        when (
            persistencePort.clearCurrent(
                ClearAccountBusinessConnectionPersistenceCommand(accountId, OffsetDateTime.now(clock), expectedConnectionId),
            )
        ) {
            is AccountBusinessConnectionClearOutcome.Cleared,
            AccountBusinessConnectionClearOutcome.NotConnected,
            -> Unit
            AccountBusinessConnectionClearOutcome.ActiveConnectionConflict ->
                throw MateException(AccountBusinessConnectionErrorCode.CONNECTION_CONFLICT)
            AccountBusinessConnectionClearOutcome.AccountNotActive -> throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        }
    }

    private fun AccountBusinessConnectionCurrentRecord.toResult(): AccountBusinessConnectionResult {
        // 저장된 업종 관측에서 가입 화면에 표시할 주력 업종 한 건을 만든다.
        val primaryIndustryResult =
            primaryIndustry?.let {
                AccountBusinessConnectionPrimaryIndustryResult(it.industryId, it.code, it.name, it.enrichedAt)
            }
        // 현재 보강 작업이 실제 사용한 보고서만 읽어 다른 시점 자료가 섞이지 않게 한다.
        val report =
            reportSnapshotId?.let { snapshotId ->
                reportQueryPort.findPinned(connection.businessNumber, snapshotId)
            }
        val basic = companyProfile
        // 번호 입력값, 나라장터 기본정보, 보고서 근거를 출처와 함께 하나의 확인 화면 결과로 합친다.
        return AccountBusinessConnectionResult(
            connectionId = connection.id,
            businessNumber = connection.businessNumber.value,
            connectionStatus = connection.status,
            verificationStatus = identityStatus,
            businessStatus = businessStatus,
            enrichmentStatus = enrichmentStatus,
            primaryIndustry = primaryIndustryResult,
            companyProfile =
                profileResultFactory.create(
                    SignupCompanyProfileResultInput(
                        businessNumber = connection.businessNumber.value,
                        businessNumberSource = SignupCompanyProfileSource.USER_INPUT,
                        companyName = basic?.companyName,
                        representativeName = basic?.representativeName,
                        representativeNameSource =
                            basic?.representativeName?.let { SignupCompanyProfileSource.NARA_COMPANY },
                        openingDate = null,
                        openingDateSource = null,
                        baseAddress = basic?.baseAddress,
                        detailAddress = basic?.detailAddress,
                        telephoneNumber = basic?.telephoneNumber,
                        companyInformationSource = basic?.let { SignupCompanyProfileSource.NARA_COMPANY },
                        companyInformationCheckedAt = basic?.observedAt,
                        primaryIndustry =
                            primaryIndustryResult?.let { SignupCompanyPrimaryIndustryResult(it.code, it.name) },
                        primaryIndustrySource =
                            primaryIndustryResult?.let { SignupCompanyProfileSource.NARA_COMPANY },
                        report = report,
                        registeredIndustries = reportQueryPort.findRegisteredIndustries(connection.accountId, connection.businessNumber),
                    ),
                ),
            enrichmentRun = enrichmentRun,
            connectedAt = connection.connectedAt,
        )
    }
}
