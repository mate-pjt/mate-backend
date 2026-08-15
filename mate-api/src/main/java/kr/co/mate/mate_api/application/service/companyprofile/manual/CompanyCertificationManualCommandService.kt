package kr.co.mate.mate_api.application.service.companyprofile.manual

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicCertificationResult
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationManualPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyCertificationManualPersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyprofile.CompanyCertificationManualPolicy
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** certification 수기 command의 ADMIN 권한·tri-state 변환·짧은 transaction을 조정한다. */
@Service
class CompanyCertificationManualCommandService(
    private val membershipQuery: CompanyMembershipQueryUseCase,
    private val persistencePort: CompanyCertificationManualPersistencePort,
    private val clock: Clock,
) : UpdateCompanyPublicCertificationUseCase {
    @Transactional
    override fun update(command: UpdateCompanyPublicCertificationCommand): CompanyPublicCertificationResult {
        requireAdmin(command.accountId, command.companyId)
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

    private fun requireAdmin(
        accountId: Long,
        companyId: Long,
    ) {
        val membership = membershipQuery.requireRole(accountId, CompanyRole.ADMIN)
        if (membership.companyId != companyId) throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
    }
}
