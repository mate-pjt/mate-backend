package kr.co.mate.mate_api.application.port.input.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole

interface CompanyMembershipQueryUseCase {
    fun findActive(accountId: Long): CompanyMembershipResult?

    fun requireRole(
        accountId: Long,
        requiredRole: CompanyRole,
    ): CompanyMembershipResult
}
