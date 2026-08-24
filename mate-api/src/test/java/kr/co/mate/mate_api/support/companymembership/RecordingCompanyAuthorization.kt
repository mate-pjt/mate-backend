package kr.co.mate.mate_api.support.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationContext
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException

class RecordingCompanyAuthorization(
    private val authorizedCompanyId: Long,
    private val denied: Boolean = false,
) : CompanyAuthorizationUseCase {
    val calls = mutableListOf<Call>()

    override fun requirePermission(
        accountId: Long,
        companyId: Long,
        permission: CompanyPermission,
    ): CompanyAuthorizationContext {
        calls += Call(accountId, companyId, permission)
        if (denied || companyId != authorizedCompanyId) {
            throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        }
        return CompanyAuthorizationContext(1L, accountId, companyId)
    }

    data class Call(
        val accountId: Long,
        val companyId: Long,
        val permission: CompanyPermission,
    )
}
