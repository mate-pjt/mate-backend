package kr.co.mate.mate_api.application.port.out.companymembership.command

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.OffsetDateTime

data class CompanyMembershipRoleChangeCommand(
    val membershipId: Long,
    val expectedRole: CompanyRole,
    val nextRole: CompanyRole,
    val updatedAt: OffsetDateTime,
)
