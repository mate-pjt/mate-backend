package kr.co.mate.mate_api.application.port.out.companymembership.result

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import java.time.OffsetDateTime

data class CompanyMembershipRecord(
    val id: Long,
    val accountId: Long,
    val companyId: Long,
    val positionId: Long,
    val positionName: String,
    val positionType: CompanyPositionType,
    val permissions: CompanyPermissionSet,
    val version: Long,
    val status: CompanyMembershipStatus,
    val joinedAt: OffsetDateTime,
    val endedAt: OffsetDateTime?,
    val endedByAccountId: Long?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)
