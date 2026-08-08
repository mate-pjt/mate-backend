package kr.co.mate.mate_api.application.port.out.companymembership.command

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.OffsetDateTime

data class CompanyMembershipInsertCommand(
    val accountId: Long,
    val companyId: Long,
    val role: CompanyRole,
    val jobTitle: String?,
    val department: String?,
    val joinedAt: OffsetDateTime,
    val createdAt: OffsetDateTime,
)
