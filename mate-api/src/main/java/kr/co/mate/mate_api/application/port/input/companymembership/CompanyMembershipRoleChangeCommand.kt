package kr.co.mate.mate_api.application.port.input.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole

data class CompanyMembershipRoleChangeCommand(
    val actorAccountId: Long,
    val membershipId: Long,
    val nextRole: CompanyRole,
)
