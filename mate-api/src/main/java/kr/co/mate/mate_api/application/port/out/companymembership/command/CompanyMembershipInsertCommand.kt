package kr.co.mate.mate_api.application.port.out.companymembership.command

import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import java.time.OffsetDateTime

data class CompanyMembershipInsertCommand(
    val accountId: Long,
    val companyId: Long,
    val positionId: Long,
    val permissions: CompanyPermissionSet,
    val joinedAt: OffsetDateTime,
    val createdAt: OffsetDateTime,
)
