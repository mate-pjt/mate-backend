package kr.co.mate.mate_api.application.port.out.companymembership.command

import java.time.OffsetDateTime

data class CompanyMembershipPositionChangeCommand(
    val membershipId: Long,
    val expectedVersion: Long,
    val positionId: Long,
    val updatedAt: OffsetDateTime,
)
