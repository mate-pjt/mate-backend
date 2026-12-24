package kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest

import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.OffsetDateTime

fun interface CompanyMembershipRequestReviewQueryUseCase {
    fun findPage(query: CompanyMembershipRequestReviewPageQuery): CompanyMembershipRequestReviewPageResult
}

fun interface CompanyMembershipRequestReviewDetailUseCase {
    fun get(query: CompanyMembershipRequestReviewDetailQuery): CompanyMembershipRequestReviewResult
}

interface CompanyMembershipRequestDecisionUseCase {
    /**
     * 현재 가입 가능한 회사에만 실제 소속을 추가하고 신청과 알림을 함께 확정한다.
     * 승인 시점에 신청자의 Google 또는 네이버 로그인 이메일이 있으면 커밋 후 안내를 한 번 시도한다.
     * 발송 실패는 승인에 영향을 주지 않으며 이미 처리한 신청을 다시 승인해도 메일을 보내지 않는다.
     * @param command 검토자, 신청 revision, 확정할 직급과 권한
     * @return 실제 소속이 반영된 신청 결과
     * @throws kr.co.mate.mate_api.global.exception.MateException 권한·신청·소속 충돌 또는 인증 회사 생성으로 가입 대상에서 제외되면 실패한다.
     */
    fun approve(command: ApproveCompanyMembershipRequestCommand): CompanyMembershipRequestReviewResult

    fun reject(command: RejectCompanyMembershipRequestCommand): CompanyMembershipRequestReviewResult
}

data class CompanyMembershipRequestReviewPageQuery(
    val actorAccountId: Long,
    val companyId: Long,
    val page: Int,
    val size: Int,
)

data class CompanyMembershipRequestReviewDetailQuery(
    val actorAccountId: Long,
    val companyId: Long,
    val requestId: Long,
)

data class ApproveCompanyMembershipRequestCommand(
    val actorAccountId: Long,
    val companyId: Long,
    val requestId: Long,
    val expectedVersion: Long,
    val representative: Boolean,
    val positionId: Long?,
    val positionName: String?,
    val preset: CompanyPermissionPreset?,
    val extraPermissionCodes: List<String>,
)

data class RejectCompanyMembershipRequestCommand(
    val actorAccountId: Long,
    val companyId: Long,
    val requestId: Long,
    val expectedVersion: Long,
    val reason: String,
)

data class CompanyMembershipRequestReviewPageResult(
    val content: List<CompanyMembershipRequestReviewResult>,
    val capabilities: CompanyMembershipRequestReviewCapabilities,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int = if (totalElements == 0L) 0 else ((totalElements - 1L) / size + 1L).toInt()
}

/** 신청자가 요청한 값과 회사가 확정한 소속 snapshot을 한 화면에서 구분해 보여준다. */
data class CompanyMembershipRequestReviewResult(
    val requestId: Long,
    val accountId: Long,
    val accountName: String?,
    val googleVerifiedEmail: Email?,
    val companyId: Long,
    val requestedRepresentative: Boolean,
    val requestedPositionId: Long?,
    val requestedPositionName: String?,
    val proposedPositionName: String?,
    val message: String?,
    val status: CompanyMembershipRequestStatus,
    val version: Long,
    val rejectionReason: String?,
    val appliedRepresentative: Boolean?,
    val appliedPositionId: Long?,
    val appliedPositionName: String?,
    val appliedMembershipId: Long?,
    val appliedRole: CompanyRole?,
    val appliedPermissions: Set<CompanyPermission>,
    val capabilities: CompanyMembershipRequestReviewCapabilities,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
)

/** 화면 표시 힌트이며 command는 같은 권한을 transaction 안에서 다시 검증한다. */
data class CompanyMembershipRequestReviewCapabilities(
    val canReview: Boolean,
    val canEditPosition: Boolean,
    val canManagePermissions: Boolean,
    val canApproveRepresentative: Boolean,
)
