package kr.co.mate.mate_api.application.port.out.companymembership.command

import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import java.time.OffsetDateTime

data class CompanyMembershipStateReplaceCommand(
    val membershipId: Long,
    val expectedVersion: Long,
    val positionId: Long,
    val permissions: CompanyPermissionSet,
    val updatedAt: OffsetDateTime,
)
