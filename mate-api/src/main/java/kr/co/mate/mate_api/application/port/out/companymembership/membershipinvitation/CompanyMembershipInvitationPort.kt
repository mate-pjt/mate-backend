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
)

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
