package kr.co.mate.mate_api.application.port.input.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.OffsetDateTime

data class CompanyMembershipResult(
    val id: Long,
    val accountId: Long,
    val companyId: Long,
    val role: CompanyRole,
    val jobTitle: String?,
    val department: String?,
    val status: CompanyMembershipStatus,
    val joinedAt: OffsetDateTime,
    val endedAt: OffsetDateTime?,
    val endedByAccountId: Long?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)
