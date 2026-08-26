package kr.co.mate.mate_api.application.port.input.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.OffsetDateTime

interface CompanyTeamMemberQueryUseCase {
    fun findPage(query: CompanyTeamMemberPageQuery): CompanyTeamMemberPageResult

    fun get(query: CompanyTeamMemberDetailQuery): CompanyTeamMemberResult
}

data class CompanyTeamMemberPageQuery(
    val actorAccountId: Long,
    val companyId: Long,
    val page: Int,
    val size: Int,
)

data class CompanyTeamMemberDetailQuery(
    val actorAccountId: Long,
    val companyId: Long,
    val membershipId: Long,
)

data class CompanyTeamMemberPageResult(
    val content: List<CompanyTeamMemberResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val capabilities: CompanyTeamCapabilities,
) {
    val totalPages: Int = if (totalElements == 0L) 0 else ((totalElements + size - 1) / size).toInt()
}

data class CompanyTeamCapabilities(
    val canInvite: Boolean,
    val canReviewRequests: Boolean,
    val canManagePositions: Boolean,
)

data class CompanyTeamMemberResult(
    val membershipId: Long,
    val accountId: Long,
    val displayName: String?,
    val contactEmail: String,
    val profileImageUrl: String?,
    val positionId: Long,
    val positionName: String,
    val positionType: CompanyPositionType,
    val role: CompanyRole,
    val permissions: Set<CompanyPermission>,
    val joinedAt: OffsetDateTime,
    val lastLoginAt: OffsetDateTime?,
    val version: Long,
    val capabilities: CompanyTeamMemberCapabilities,
)

data class CompanyTeamMemberCapabilities(
    val canChangePermissions: Boolean,
    val canChangePosition: Boolean,
    val canRemove: Boolean,
    val canSelfDemote: Boolean,
    val canLeave: Boolean,
)
