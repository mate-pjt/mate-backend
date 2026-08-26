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
