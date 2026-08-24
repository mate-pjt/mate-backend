package kr.co.mate.mate_api.application.service.companyprofile.manual

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicCertificationResult
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationUseCase
import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationManualPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyCertificationManualPersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.CompanyCertificationManualPolicy
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** certification 수기 command의 편집 leaf·tri-state 변환·짧은 transaction을 조정한다. */
@Service
class CompanyCertificationManualCommandService(
    private val companyLocks: CompanyMutationLockPort,
    private val authorization: CompanyAuthorizationUseCase,
    private val persistencePort: CompanyCertificationManualPersistencePort,
    private val clock: Clock,
) : UpdateCompanyPublicCertificationUseCase {
    @Transactional
    override fun update(command: UpdateCompanyPublicCertificationCommand): CompanyPublicCertificationResult {
        if (!companyLocks.lockCompany(command.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        authorization.requirePermission(command.accountId, command.companyId, CompanyPermission.COMPANY_INFORMATION_EDIT)
        if (command.expectedVersion < 0L) throw MateException(CompanyProfileManualErrorCode.INVALID_CERTIFICATION_INPUT)
        val stored =
            persistencePort.update(
                UpdateCompanyCertificationManualPersistenceCommand(
                    command.companyId,
                    command.accountId,
                    command.certificationType,
                    CompanyCertificationManualPolicy.statusOf(command.value),
                    command.expectedVersion,
                    OffsetDateTime.now(clock),
                ),
            )
        return CompanyPublicCertificationResult(
            stored.type,
            stored.status,
            stored.version,
            CompanyProfileValueSource.ADMIN_MANUAL,
            null,
            stored.confirmedAt,
        )
    }
}
