package kr.co.mate.mate_api.application.service.companyprofile.manual

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyConstructionCapabilityAssessmentResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyCapabilityAssessmentCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyCapabilityAssessmentUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.DeleteCompanyCapabilityAssessmentCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.DeleteCompanyCapabilityAssessmentUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyCapabilityAssessmentCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyCapabilityAssessmentUseCase
import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityManualPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityManualStoredValue
import kr.co.mate.mate_api.application.port.out.companyprofile.CreateCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.DeleteCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualPolicy
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** capability 수기 command의 편집 leaf·입력 검증·짧은 transaction을 조정한다. */
@Service
class CompanyCapabilityManualCommandService(
    private val companyLocks: CompanyMutationLockPort,
    private val authorization: CompanyAuthorizationUseCase,
    private val persistencePort: CompanyCapabilityManualPersistencePort,
    private val clock: Clock,
) : CreateCompanyCapabilityAssessmentUseCase,
    UpdateCompanyCapabilityAssessmentUseCase,
    DeleteCompanyCapabilityAssessmentUseCase {
    @Transactional
    override fun create(command: CreateCompanyCapabilityAssessmentCommand): CompanyConstructionCapabilityAssessmentResult {
        requireCompanyLock(command.companyId)
        requireEditPermission(command.accountId, command.companyId)
        val input =
            validate {
                CompanyCapabilityManualPolicy.validateCreate(
                    command.assessmentSubjectName,
                    command.amountKrw,
                    command.assessmentYear,
                    command.representativeLicense,
                    currentYear(),
                )
            }
        return persistencePort
            .create(
                CreateCompanyCapabilityManualPersistenceCommand(
                    command.companyId,
                    command.accountId,
                    command.industryId,
                    input,
                    now(),
                ),
            ).toResult()
    }

    @Transactional
    override fun update(command: UpdateCompanyCapabilityAssessmentCommand): CompanyConstructionCapabilityAssessmentResult {
        requireCompanyLock(command.companyId)
        requireEditPermission(command.accountId, command.companyId)
        val values =
            validate {
                require(command.expectedVersion >= 0L)
                CompanyCapabilityManualPolicy.validateValues(
                    command.amountKrw,
                    command.assessmentYear,
                    command.representativeLicense,
                    currentYear(),
                )
            }
        return persistencePort
            .update(
                UpdateCompanyCapabilityManualPersistenceCommand(
                    command.companyId,
                    command.accountId,
                    command.assessmentId,
                    values,
                    command.expectedVersion,
                    now(),
                ),
            ).toResult()
    }

    @Transactional
    override fun delete(command: DeleteCompanyCapabilityAssessmentCommand) {
        requireCompanyLock(command.companyId)
        requireEditPermission(command.accountId, command.companyId)
        persistencePort.delete(
            DeleteCompanyCapabilityManualPersistenceCommand(command.companyId, command.accountId, command.assessmentId, now()),
        )
    }

    private fun requireEditPermission(
        accountId: Long,
        companyId: Long,
    ) {
        authorization.requirePermission(accountId, companyId, CompanyPermission.COMPANY_INFORMATION_EDIT)
    }

    private fun requireCompanyLock(companyId: Long) {
        if (!companyLocks.lockCompany(companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
    }

    private fun currentYear(): Int = LocalDate.ofInstant(clock.instant(), SEOUL).year

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    private fun <T> validate(block: () -> T): T =
        try {
            block()
        } catch (_: IllegalArgumentException) {
            throw MateException(CompanyProfileManualErrorCode.INVALID_CAPABILITY_INPUT)
        }

    private fun CompanyCapabilityManualStoredValue.toResult(): CompanyConstructionCapabilityAssessmentResult =
        CompanyConstructionCapabilityAssessmentResult(
            assessmentId,
            version,
            assessmentSubjectName,
            amountKrw,
            assessmentYear,
            representativeLicense,
            null,
            CompanyProfileValueSource.ADMIN_MANUAL,
        )

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
