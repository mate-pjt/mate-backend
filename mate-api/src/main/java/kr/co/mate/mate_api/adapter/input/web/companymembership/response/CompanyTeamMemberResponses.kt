package kr.co.mate.mate_api.adapter.input.web.companymembership.response

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberResult
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.OffsetDateTime

data class CompanyTeamMemberPageResponse(
    val content: List<CompanyTeamMemberResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val capabilities: CompanyTeamCapabilitiesResponse,
)

data class CompanyTeamCapabilitiesResponse(
    val canInvite: Boolean,
    val canReviewRequests: Boolean,
    val canManagePositions: Boolean,
)

data class CompanyTeamMemberResponse(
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
    val capabilities: CompanyTeamMemberCapabilitiesResponse,
)

/** 기존 직접 행동과 별도의 요청 시작·본인 대표자 취임 가능 여부다. */
data class CompanyTeamMemberCapabilitiesResponse(
    val canChangePermissions: Boolean,
    val canChangePosition: Boolean,
    val canRemove: Boolean,
    val canSelfDemote: Boolean,
    val canLeave: Boolean,
    /** 요청 편집을 시작할 수 있음. 최종 제출 내용의 승인을 보장하지 않는다. */
    val canRequestPermissionChange: Boolean = false,
    val canRequestPositionChange: Boolean = false,
    val canRequestRemoval: Boolean = false,
    val canAppointSelfRepresentative: Boolean = false,
)

/**
 * @receiver 팀원 목록과 실행자의 현재 행동 가능 여부
 * @return 요청 시작 capability를 포함한 HTTP 페이지
 */
fun CompanyTeamMemberPageResult.toResponse() =
    CompanyTeamMemberPageResponse(
        content.map(CompanyTeamMemberResult::toResponse),
        page,
        size,
        totalElements,
        totalPages,
        capabilities.toResponse(),
    )

/**
 * @receiver 팀원 정보와 실행자의 현재 행동 가능 여부
 * @return 직접 변경과 요청 시작을 구분한 HTTP 팀원 행
 */
fun CompanyTeamMemberResult.toResponse() =
    CompanyTeamMemberResponse(
        membershipId,
        accountId,
        displayName,
        contactEmail,
        profileImageUrl,
        positionId,
        positionName,
        positionType,
        role,
        permissions,
        joinedAt,
        lastLoginAt,
        version,
        capabilities.toResponse(),
    )

private fun CompanyTeamMemberCapabilities.toResponse() =
    CompanyTeamMemberCapabilitiesResponse(
        canChangePermissions,
        canChangePosition,
        canRemove,
        canSelfDemote,
        canLeave,
        canRequestPermissionChange,
        canRequestPositionChange,
        canRequestRemoval,
        canAppointSelfRepresentative,
    )

private fun CompanyTeamCapabilities.toResponse() = CompanyTeamCapabilitiesResponse(canInvite, canReviewRequests, canManagePositions)
