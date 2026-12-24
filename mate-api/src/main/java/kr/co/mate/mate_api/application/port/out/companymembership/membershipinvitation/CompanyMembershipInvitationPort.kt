package kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import java.time.OffsetDateTime

interface CompanyMembershipInvitationPort {
    fun findById(invitationId: Long): CompanyMembershipInvitationRecord?

    fun findByIdForUpdate(invitationId: Long): CompanyMembershipInvitationRecord?

    fun findPendingByCompanyAndEmail(
        companyId: Long,
        email: String,
    ): CompanyMembershipInvitationRecord?

    fun findByTokenDigest(tokenDigest: String): CompanyMembershipInvitationRecord?

    fun findPendingByTokenDigestForUpdate(tokenDigest: String): CompanyMembershipInvitationRecord?

    fun findCompanyPage(query: CompanyMembershipInvitationPageReadQuery): CompanyMembershipInvitationPageReadModel

    fun insert(command: CompanyMembershipInvitationInsertCommand): CompanyMembershipInvitationRecord

    fun update(command: CompanyMembershipInvitationUpdateCommand): Boolean

    fun resend(command: CompanyMembershipInvitationResendCommand): Boolean

    fun cancel(command: CompanyMembershipInvitationCancelCommand): Boolean

    fun expireIfDue(
        invitationId: Long,
        expectedVersion: Long,
        now: OffsetDateTime,
    ): Boolean

    fun decline(command: CompanyMembershipInvitationDeclineCommand): Boolean

    fun accept(command: CompanyMembershipInvitationAcceptCommand): Boolean

    /**
     * 소속이 정해진 계정에게 온 나머지 대기 초대를 취소한다. 이메일이 같아도 다른 계정에 지정된 초대는 남긴다.
     * @param accountId 소속이 정해진 계정. 이 계정에 지정된 초대는 이메일과 상관없이 취소한다.
     * @param normalizedEmail 계정의 로그인 이메일. 대상 계정이 정해지지 않은 초대는 이 주소로 온 것만 취소한다.
     * @param excludedInvitationId 방금 수락해 남겨 둘 초대. 없으면 null이다.
     * @param completedAt 취소를 기록할 시각
     * @return 취소한 초대 수
     */
    fun cancelOtherPending(
        accountId: Long,
        normalizedEmail: String,
        excludedInvitationId: Long?,
        completedAt: OffsetDateTime,
    ): Int

    fun cancelPendingByCompany(
        companyId: Long,
        canceledByAccountId: Long,
        completedAt: OffsetDateTime,
    ): Int

    /**
     * 회사의 대기 초대 중 계정 또는 이메일로 지정한 수신자에 해당하는 초대를 취소한다.
     * @param companyId 초대를 보낸 회사 ID
     * @param accountIds 취소 대상 수신자 계정 ID 집합
     * @param normalizedEmails 같은 대상의 정규화 이메일 집합. 계정 또는 이메일 중 하나가 일치하면 포함한다
     * @param canceledByAccountId 취소 이력에 기록할 실행자 계정 ID
     * @param completedAt 취소·완료·수정 이력에 함께 저장할 사건 시각
     * @return 취소한 대기 초대 수. 두 수신자 집합이 비었거나 일치하는 대기 초대가 없으면 0
     */
    fun cancelPendingByCompanyForRecipients(
        companyId: Long,
        accountIds: Set<Long>,
        normalizedEmails: Set<String>,
        canceledByAccountId: Long,
        completedAt: OffsetDateTime,
    ): Int

    fun replacePermissions(
        invitationId: Long,
        permissions: Set<CompanyPermission>,
        createdAt: OffsetDateTime,
    )

    fun insertDelivery(
        invitationId: Long,
        deliveryVersion: Long,
        requestedAt: OffsetDateTime,
    )

    fun supersedePendingDeliveries(
        invitationId: Long,
        excludedDeliveryVersion: Long,
    ): Int

    fun claimDelivery(
        invitationId: Long,
        deliveryVersion: Long,
        claimedAt: OffsetDateTime,
    ): Boolean

    fun completeDelivery(
        invitationId: Long,
        deliveryVersion: Long,
        status: CompanyMembershipInvitationMailStatus,
        completedAt: OffsetDateTime,
    ): Boolean

    fun insertHandoff(command: CompanyMembershipInvitationHandoffInsertCommand): CompanyMembershipInvitationHandoffRecord

    fun findHandoffByDigest(handoffDigest: String): CompanyMembershipInvitationHandoffRecord?

    fun findHandoffByDigestForUpdate(handoffDigest: String): CompanyMembershipInvitationHandoffRecord?

    fun consumeHandoff(
        handoffId: Long,
        consumedAt: OffsetDateTime,
    ): Boolean
}

data class CompanyMembershipInvitationInsertCommand(
    val companyId: Long,
    val invitedEmail: String,
    val invitedAccountId: Long?,
    val inviteeDisplayName: String,
    val invitedByAccountId: Long,
    val representative: Boolean,
    val requestedPositionId: Long?,
    val proposedPositionName: String?,
    val message: String?,
    val permissions: Set<CompanyPermission>,
    val tokenDigest: String,
    val expiresAt: OffsetDateTime,
    val createdAt: OffsetDateTime,
)

data class CompanyMembershipInvitationUpdateCommand(
    val invitationId: Long,
    val expectedVersion: Long,
    val inviteeDisplayName: String,
    val representative: Boolean,
    val requestedPositionId: Long?,
    val proposedPositionName: String?,
    val message: String?,
    val updatedAt: OffsetDateTime,
)

data class CompanyMembershipInvitationResendCommand(
    val invitationId: Long,
    val expectedVersion: Long,
    val tokenDigest: String,
    val expiresAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

data class CompanyMembershipInvitationCancelCommand(
    val invitationId: Long,
    val expectedVersion: Long,
    val canceledByAccountId: Long,
    val canceledAt: OffsetDateTime,
)

data class CompanyMembershipInvitationDeclineCommand(
    val invitationId: Long,
    val expectedVersion: Long,
    val accountId: Long,
    val declinedAt: OffsetDateTime,
)

data class CompanyMembershipInvitationAcceptCommand(
    val invitationId: Long,
    val expectedVersion: Long,
    val accountId: Long,
    val membershipId: Long,
    val positionId: Long,
    val acceptedAt: OffsetDateTime,
)

data class CompanyMembershipInvitationHandoffInsertCommand(
    val handoffDigest: String,
    val invitationId: Long,
    val invitationDeliveryVersion: Long,
    val expiresAt: OffsetDateTime,
    val createdAt: OffsetDateTime,
)

data class CompanyMembershipInvitationHandoffRecord(
    val id: Long,
    val invitationId: Long,
    val invitationDeliveryVersion: Long,
    val expiresAt: OffsetDateTime,
    val consumedAt: OffsetDateTime?,
)

data class CompanyMembershipInvitationRecord(
    val id: Long,
    val companyId: Long,
    val companyName: String,
    val companyBusinessNumber: String,
    val invitedEmail: String,
    val invitedAccountId: Long?,
    val inviteeDisplayName: String,
    val invitedByAccountId: Long,
    val inviterName: String?,
    val representative: Boolean,
    val requestedPositionId: Long?,
    val requestedPositionName: String?,
    val proposedPositionName: String?,
    val message: String?,
    val permissions: Set<CompanyPermission>,
    val status: CompanyMembershipInvitationStatus,
    val version: Long,
    val deliveryVersion: Long,
    val deliveryStatus: CompanyMembershipInvitationMailStatus,
    val expiresAt: OffsetDateTime,
    val appliedPositionId: Long?,
    val appliedMembershipId: Long?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
) {
    /**
     * 초대 이메일을 쓰는 계정이 이 초대를 받을 수 있는지 판단한다. 같은 이메일로 따로 만든 계정이 있을 수 있어 계정까지 본다.
     * @param accountId 로그인 이메일이 초대 이메일과 같은 계정
     * @return 보낼 때 대상 계정이 정해지지 않았거나 그 대상이 이 계정이면 true
     */
    fun isReceivableBy(accountId: Long): Boolean = invitedAccountId == null || invitedAccountId == accountId
}

data class CompanyMembershipInvitationPageReadQuery(
    val companyId: Long,
    val page: Int,
    val size: Int,
)

data class CompanyMembershipInvitationPageReadModel(
    val content: List<CompanyMembershipInvitationRecord>,
    val totalElements: Long,
)

class PendingCompanyMembershipInvitationConflictException(
    cause: Throwable,
) : RuntimeException(cause)
