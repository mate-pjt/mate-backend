package kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import java.time.OffsetDateTime

/** 소속 신청 조회와 row 잠금·상태 변경 primitive를 제공한다. */
interface CompanyMembershipRequestPort {
    fun findPendingByAccountId(accountId: Long): CompanyMembershipRequestRecord?

    fun findLatestByAccountId(accountId: Long): CompanyMembershipRequestRecord?

    fun findById(requestId: Long): CompanyMembershipRequestRecord?

    fun findByIdForUpdate(requestId: Long): CompanyMembershipRequestRecord?

    fun insert(command: CompanyMembershipRequestInsertCommand): CompanyMembershipRequestRecord

    fun cancel(command: CompanyMembershipRequestCancelCommand): Boolean

    fun approve(command: CompanyMembershipRequestApproveCommand): Boolean

    fun reject(command: CompanyMembershipRequestRejectCommand): Boolean

    fun cancelOtherPending(
        accountId: Long,
        excludedRequestId: Long,
        canceledAt: OffsetDateTime,
    ): Int

    fun cancelAllPending(
        accountId: Long,
        canceledAt: OffsetDateTime,
    ): Int
}

data class CompanyMembershipRequestInsertCommand(
    val accountId: Long,
    val companyId: Long,
    val requestedRepresentative: Boolean,
    val requestedPositionId: Long?,
    val proposedPositionName: String?,
    val message: String?,
    val createdAt: OffsetDateTime,
)

data class CompanyMembershipRequestCancelCommand(
    val requestId: Long,
    val expectedVersion: Long,
    val canceledAt: OffsetDateTime,
)

data class CompanyMembershipRequestApproveCommand(
    val requestId: Long,
    val expectedVersion: Long,
    val decidedByAccountId: Long,
    val appliedRepresentative: Boolean,
    val appliedPositionId: Long,
    val appliedMembershipId: Long,
    val appliedPermissions: Set<CompanyPermission>,
    val decidedAt: OffsetDateTime,
)

data class CompanyMembershipRequestRejectCommand(
    val requestId: Long,
    val expectedVersion: Long,
    val decidedByAccountId: Long,
    val reason: String,
    val decidedAt: OffsetDateTime,
)

/** 신청 row와 사용자에게 표시할 회사·요청 직급 snapshot을 함께 반환한다. */
data class CompanyMembershipRequestRecord(
    val id: Long,
    val accountId: Long,
    val companyId: Long,
    val companyName: String,
    val businessNumber: String,
    val baseAddress: String?,
    val verificationStatus: CompanyVerificationStatus,
    val requestedRepresentative: Boolean,
    val requestedPositionId: Long?,
    val requestedPositionName: String?,
    val proposedPositionName: String?,
    val message: String?,
    val status: CompanyMembershipRequestStatus,
    val version: Long,
    val rejectionReason: String?,
    val decidedByAccountId: Long?,
    val decisionAt: OffsetDateTime?,
    val appliedRepresentative: Boolean?,
    val appliedPositionId: Long?,
    val appliedPositionName: String?,
    val appliedMembershipId: Long?,
    val appliedPermissions: Set<CompanyPermission>,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
    /** 신청자에게 보여 주는 회사 요약으로, 회사 측 검토 목록에서는 읽지 않는다. */
    val maskedRepresentativeName: String? = null,
    val primaryIndustryName: String? = null,
)

/** account별 단일 PENDING unique 충돌을 application 오류로 번역하기 위한 경계 예외다. */
class PendingCompanyMembershipRequestConflictException(
    cause: Throwable,
) : RuntimeException(cause)
