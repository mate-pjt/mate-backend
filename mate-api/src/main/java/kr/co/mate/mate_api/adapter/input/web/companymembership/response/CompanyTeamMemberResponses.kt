package kr.co.mate.mate_api.adapter.input.web.companymembership.response

import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberResult
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.LocalDate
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

/** 팀원의 계정 선택 입력 정보를 포함하며 두 미등록 값은 각각 null이다. */
data class CompanyTeamMemberResponse(
    val membershipId: Long,
    val accountId: Long,
    val displayName: String?,
    val contactEmail: String,
    val profileImageUrl: String?,
    @get:JsonInclude(JsonInclude.Include.ALWAYS)
    @get:Schema(
        description = "계정 생년월일. 미등록이면 null이며 키는 항상 포함",
        types = ["string", "null"],
        format = "date",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val birthDate: LocalDate?,
    @get:JsonInclude(JsonInclude.Include.ALWAYS)
    @get:Schema(
        description = "계정 선택 입력 연락처. 하이픈 없는 PhoneNumber 저장 문자열이며 선행 0 유지. 인증 완료 번호를 뜻하지 않음. 미등록이면 null",
        types = ["string", "null"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val mobilePhone: String?,
    val positionId: Long,
    val positionName: String,
    val positionType: CompanyPositionType,
    val role: CompanyRole,
    val permissions: Set<CompanyPermission>,
    val joinedAt: OffsetDateTime,
    val lastLoginAt: OffsetDateTime?,
    val version: Long,
    val capabilities: CompanyTeamMemberCapabilitiesResponse,
) {
    /**
     * 계정 선택 입력 정보가 진단 문자열에 노출되지 않게 한다.
     * @return 식별자와 개인정보 비공개 표시만 포함한 진단 문자열
     */
    override fun toString(): String = "CompanyTeamMemberResponse(membershipId=$membershipId, accountId=$accountId, profile=[REDACTED])"
}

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
        birthDate,
        mobilePhone,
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
