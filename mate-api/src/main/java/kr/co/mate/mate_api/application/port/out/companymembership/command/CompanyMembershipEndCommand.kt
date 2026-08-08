package kr.co.mate.mate_api.application.port.out.companymembership.command

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import java.time.OffsetDateTime

data class CompanyMembershipEndCommand(
    val membershipId: Long,
    val joinedAt: OffsetDateTime,
    val targetStatus: CompanyMembershipStatus,
    val endedAt: OffsetDateTime,
    val endedByAccountId: Long,
    val updatedAt: OffsetDateTime,
)
