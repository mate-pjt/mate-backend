package kr.co.mate.mate_api.application.service.companyprofile.query

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicCertificationResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicCertificationsResult
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicCertificationsCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicCertificationsUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicCertificationReadPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileQueryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 세 certification의 ADMIN 권한과 row 부재 UNKNOWN 보완을 소유하는 조회 service다. */
@Service
class CompanyPublicCertificationQueryService(
    private val membershipQuery: CompanyMembershipQueryUseCase,
    private val readPort: CompanyPublicCertificationReadPort,
) : GetCompanyPublicCertificationsUseCase {
    /** 저장 row는 provenance를 유지하고 누락 type만 provenance 없는 UNKNOWN으로 만든다. */
    @Transactional(readOnly = true)
    override fun get(command: GetCompanyPublicCertificationsCommand): CompanyPublicCertificationsResult {
        requireCompanyAdmin(command.accountId, command.companyId)
        val stored = readPort.findActive(command.companyId, EXPECTED_TYPES.size + 1)
        if (stored.size > EXPECTED_TYPES.size || stored.map { it.type }.distinct().size != stored.size) {
            throw MateException(CompanyProfileQueryErrorCode.RESULT_LIMIT_EXCEEDED)
        }
        val byType = stored.associateBy { it.type }
        return CompanyPublicCertificationsResult(
            EXPECTED_TYPES.map { type ->
                byType[type]?.let {
                    CompanyPublicCertificationResult(it.type, it.status, it.version, it.source, it.snapshotDate, it.confirmedAt)
                } ?: CompanyPublicCertificationResult(type, CompanyProfileCertificationStatus.UNKNOWN, 0L, null, null, null)
            },
        )
    }

    private fun requireCompanyAdmin(
        accountId: Long,
        companyId: Long,
    ) {
        val membership = membershipQuery.requireRole(accountId, CompanyRole.ADMIN)
        if (membership.companyId != companyId) throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
    }

    private companion object {
        val EXPECTED_TYPES =
            listOf(
                ProcurementCompanyCertificationType.WOMEN_OWNED,
                ProcurementCompanyCertificationType.DISABLED_OWNED,
                ProcurementCompanyCertificationType.SOCIAL_ENTERPRISE,
            )
    }
}
