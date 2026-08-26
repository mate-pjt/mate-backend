package kr.co.mate.mate_api.application.port.out.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import java.time.OffsetDateTime

interface CompanyTeamMemberQueryPort {
    fun findPage(query: CompanyTeamMemberPageReadQuery): CompanyTeamMemberPageReadModel

    fun findById(
        companyId: Long,
        membershipId: Long,
    ): CompanyTeamMemberReadModel?
}

data class CompanyTeamMemberPageReadQuery(
    val companyId: Long,
    val page: Int,
    val size: Int,
)

data class CompanyTeamMemberPageReadModel(
    val content: List<CompanyTeamMemberReadModel>,
    val totalElements: Long,
)

data class CompanyTeamMemberReadModel(
    val membershipId: Long,
    val accountId: Long,
    val displayName: String?,
    val contactEmail: String,
    val profileImageUrl: String?,
    val positionId: Long,
    val positionName: String,
    val positionType: CompanyPositionType,
    val permissions: CompanyPermissionSet,
    val joinedAt: OffsetDateTime,
    val lastLoginAt: OffsetDateTime?,
    val version: Long,
)

fun interface CompanyPermissionRecipientQueryPort {
    fun findActiveAccountIdsWithPermission(
        companyId: Long,
        permission: CompanyPermission,
    ): Set<Long>
}
