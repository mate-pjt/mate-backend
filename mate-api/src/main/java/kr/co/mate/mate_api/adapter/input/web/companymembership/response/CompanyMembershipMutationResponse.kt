package kr.co.mate.mate_api.adapter.input.web.companymembership.response

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.OffsetDateTime

data class CompanyMembershipMutationResponse(
    val membershipId: Long,
    val accountId: Long,
    val companyId: Long,
    val role: CompanyRole,
    val positionId: Long,
    val positionName: String,
    val positionType: CompanyPositionType,
    val permissions: Set<CompanyPermission>,
    val version: Long,
    val status: CompanyMembershipStatus,
    val joinedAt: OffsetDateTime,
    val endedAt: OffsetDateTime?,
    val endedByAccountId: Long?,
    val updatedAt: OffsetDateTime,
)

fun CompanyMembershipResult.toMutationResponse() =
    CompanyMembershipMutationResponse(
        id,
        accountId,
        companyId,
        role,
        positionId,
        positionName,
        positionType,
        permissions,
        version,
        status,
        joinedAt,
        endedAt,
        endedByAccountId,
        updatedAt,
    )
