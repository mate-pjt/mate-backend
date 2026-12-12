package kr.co.mate.mate_api.application.port.input.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.LocalDate
import java.time.OffsetDateTime

/**
 * 같은 회사의 팀 조회 권한 보유자에게 계정 선택 입력 정보와 행동 가능 여부를 제공한다.
 * 조회 전용 구성원도 같은 정보를 읽으며, 편집 가능 여부는 별도로 계산한다.
 */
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

/** 팀원의 계정 선택 입력 정보를 포함하며 두 미등록 값은 각각 null이다. */
data class CompanyTeamMemberResult(
    val membershipId: Long,
    val accountId: Long,
    val displayName: String?,
    val contactEmail: String,
    val profileImageUrl: String?,
    val birthDate: LocalDate?,
    val mobilePhone: String?,
    val positionId: Long,
    val positionName: String,
    val positionType: CompanyPositionType,
    val role: CompanyRole,
    val permissions: Set<CompanyPermission>,
    val joinedAt: OffsetDateTime,
    val lastLoginAt: OffsetDateTime?,
    val version: Long,
    val capabilities: CompanyTeamMemberCapabilities,
) {
    /**
     * 계정 선택 입력 정보가 진단 문자열에 노출되지 않게 한다.
     * @return 식별자와 개인정보 비공개 표시만 포함한 진단 문자열
     */
    override fun toString(): String = "CompanyTeamMemberResult(membershipId=$membershipId, accountId=$accountId, profile=[REDACTED])"
}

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
