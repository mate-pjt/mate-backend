package kr.co.mate.mate_api.application.port.input.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole

data class CompanyMembershipCreateCommand(
    val accountId: Long,
    val companyId: Long,
    val role: CompanyRole,
    val jobTitle: String?,
    val department: String?,
)
