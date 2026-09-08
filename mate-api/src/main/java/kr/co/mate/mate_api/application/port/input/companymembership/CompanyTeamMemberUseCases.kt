package kr.co.mate.mate_api.application.port.input.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.OffsetDateTime

/** 팀 조회와 현재 실행자의 직접·요청 편집 시작 가능 여부를 제공한다. */
interface CompanyTeamMemberQueryUseCase {
    /**
     * @param query 현재 계정과 회사, 0 기반 페이지 및 1..100 크기
     * @return 현재 팀원 페이지와 행동 가능 여부. 빈 페이지는 조회 가능한 팀원이 없다는 뜻
     * @throws kr.co.mate.mate_api.global.exception.MateException 회사 조회 권한이나 페이지 입력이 유효하지 않은 경우
     */
    fun findPage(query: CompanyTeamMemberPageQuery): CompanyTeamMemberPageResult

    /**
     * @param query 현재 계정과 회사 안의 대상 소속
     * @return 팀원 상세와 편집 시작 가능 여부. 구체적인 변경 내용은 제출 때 재검사한다
     * @throws kr.co.mate.mate_api.global.exception.MateException 회사 조회 권한이 없거나 대상 소속을 찾을 수 없는 경우
     */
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

/** 기존 직접 행동과 별도의 요청 시작·본인 대표자 취임 가능 여부다. */
data class CompanyTeamMemberCapabilities(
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
