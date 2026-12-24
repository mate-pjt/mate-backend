package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershipinvitation

import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationAcceptCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationCancelCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationDeclineCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationHandoffInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationHandoffRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPageReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationResendCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationUpdateCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.PendingCompanyMembershipInvitationConflictException
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMembershipInvitationHandoffsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATION_HANDOFFS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 초대 내용, 확정 권한, 메일 발송 상태와 로그인 후 이어보기 정보를 DB에서 읽고 쓰는 기능만 제공한다. */
@Repository
class CompanyMembershipInvitationPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyMembershipInvitationPort {
    private val inviter = ACCOUNTS.`as`("invitation_inviter")
    private val requestedPosition = COMPANY_POSITIONS.`as`("invitation_requested_position")

    override fun findById(invitationId: Long): CompanyMembershipInvitationRecord? =
        selectBase()
            .where(COMPANY_MEMBERSHIP_INVITATIONS.ID.eq(invitationId))
            .fetchOne(::toRecord)

    override fun findByIdForUpdate(invitationId: Long): CompanyMembershipInvitationRecord? {
        val id =
            dsl
                .select(COMPANY_MEMBERSHIP_INVITATIONS.ID)
                .from(COMPANY_MEMBERSHIP_INVITATIONS)
                .where(COMPANY_MEMBERSHIP_INVITATIONS.ID.eq(invitationId))
                .forUpdate()
                .fetchOne(COMPANY_MEMBERSHIP_INVITATIONS.ID) ?: return null
        return findById(id)
    }

    override fun findPendingByCompanyAndEmail(
        companyId: Long,
        email: String,
    ): CompanyMembershipInvitationRecord? =
        selectBase()
            .where(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.eq(companyId))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.INVITED_EMAIL.eq(email))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
            .fetchOne(::toRecord)

    override fun findByTokenDigest(tokenDigest: String): CompanyMembershipInvitationRecord? =
        selectBase()
            .where(COMPANY_MEMBERSHIP_INVITATIONS.TOKEN_DIGEST.eq(tokenDigest))
            .fetchOne(::toRecord)

    override fun findPendingByTokenDigestForUpdate(tokenDigest: String): CompanyMembershipInvitationRecord? {
        val id =
            dsl
                .select(COMPANY_MEMBERSHIP_INVITATIONS.ID)
                .from(COMPANY_MEMBERSHIP_INVITATIONS)
                .where(COMPANY_MEMBERSHIP_INVITATIONS.TOKEN_DIGEST.eq(tokenDigest))
                .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
                .forUpdate()
                .fetchOne(COMPANY_MEMBERSHIP_INVITATIONS.ID) ?: return null
        return findById(id)
    }

    override fun findCompanyPage(query: CompanyMembershipInvitationPageReadQuery): CompanyMembershipInvitationPageReadModel {
        val condition =
            COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.eq(query.companyId).and(
                COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name),
            )
        val rows =
            selectBase()
                .where(condition)
                .orderBy(COMPANY_MEMBERSHIP_INVITATIONS.CREATED_AT.desc(), COMPANY_MEMBERSHIP_INVITATIONS.ID.desc())
                .limit(query.size)
                .offset(query.page.toLong() * query.size)
                .fetch()
        val ids = rows.map { requireNotNull(it[COMPANY_MEMBERSHIP_INVITATIONS.ID]) }
        val permissions = loadPermissions(ids)
        val deliveries = loadCurrentDeliveryStatuses(ids)
        val content =
            rows.map { row ->
                val id = requireNotNull(row[COMPANY_MEMBERSHIP_INVITATIONS.ID])
                toRecord(
                    row,
                    permissions[id].orEmpty(),
                    deliveries[id] ?: throw persistenceError("회사 초대 메일 delivery가 없습니다. invitationId=$id"),
                )
            }
        val total =
            dsl
                .selectCount()
                .from(COMPANY_MEMBERSHIP_INVITATIONS)
                .where(condition)
                .fetchOne(0, Long::class.java) ?: 0L
        return CompanyMembershipInvitationPageReadModel(content, total)
    }

    @Transactional
    override fun insert(command: CompanyMembershipInvitationInsertCommand): CompanyMembershipInvitationRecord {
        try {
            val id =
                dsl
                    .insertInto(COMPANY_MEMBERSHIP_INVITATIONS)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID, command.companyId)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.INVITED_EMAIL, command.invitedEmail)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.INVITED_ACCOUNT_ID, command.invitedAccountId)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.INVITEE_DISPLAY_NAME, command.inviteeDisplayName)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.INVITED_BY_ACCOUNT_ID, command.invitedByAccountId)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.REPRESENTATIVE, command.representative)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.REQUESTED_POSITION_ID, command.requestedPositionId)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.PROPOSED_POSITION_NAME, command.proposedPositionName)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.MESSAGE, command.message)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.STATUS, CompanyMembershipInvitationStatus.PENDING.name)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.VERSION, 1L)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.TOKEN_DIGEST, command.tokenDigest)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.DELIVERY_VERSION, 1L)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.EXPIRES_AT, command.expiresAt)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.CREATED_AT, command.createdAt)
                    .set(COMPANY_MEMBERSHIP_INVITATIONS.UPDATED_AT, command.createdAt)
                    .returning(COMPANY_MEMBERSHIP_INVITATIONS.ID)
                    .fetchOne(COMPANY_MEMBERSHIP_INVITATIONS.ID)
                    ?: throw persistenceError("회사 초대 저장 결과가 없습니다.")
            replacePermissions(id, command.permissions, command.createdAt)
            insertDelivery(id, 1L, command.createdAt)
            return findById(id) ?: throw persistenceError("저장한 회사 초대를 읽을 수 없습니다. invitationId=$id")
        } catch (exception: DataIntegrityViolationException) {
            if (exception.constraintName() == PENDING_COMPANY_EMAIL_CONSTRAINT) {
                throw PendingCompanyMembershipInvitationConflictException(exception)
            }
            throw persistenceError("회사 초대 저장에 실패했습니다.", exception)
        }
    }

    override fun update(command: CompanyMembershipInvitationUpdateCommand): Boolean =
        dsl
            .update(COMPANY_MEMBERSHIP_INVITATIONS)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.INVITEE_DISPLAY_NAME, command.inviteeDisplayName)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.REPRESENTATIVE, command.representative)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.REQUESTED_POSITION_ID, command.requestedPositionId)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.PROPOSED_POSITION_NAME, command.proposedPositionName)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.MESSAGE, command.message)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.VERSION, COMPANY_MEMBERSHIP_INVITATIONS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIP_INVITATIONS.UPDATED_AT, command.updatedAt)
            .where(COMPANY_MEMBERSHIP_INVITATIONS.ID.eq(command.invitationId))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.VERSION.eq(command.expectedVersion))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
            .execute() == 1

    override fun resend(command: CompanyMembershipInvitationResendCommand): Boolean =
        dsl
            .update(COMPANY_MEMBERSHIP_INVITATIONS)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.TOKEN_DIGEST, command.tokenDigest)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.EXPIRES_AT, command.expiresAt)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.DELIVERY_VERSION, COMPANY_MEMBERSHIP_INVITATIONS.DELIVERY_VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIP_INVITATIONS.VERSION, COMPANY_MEMBERSHIP_INVITATIONS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIP_INVITATIONS.UPDATED_AT, command.updatedAt)
            .where(COMPANY_MEMBERSHIP_INVITATIONS.ID.eq(command.invitationId))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.VERSION.eq(command.expectedVersion))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
            .execute() == 1

    override fun cancel(command: CompanyMembershipInvitationCancelCommand): Boolean =
        dsl
            .update(COMPANY_MEMBERSHIP_INVITATIONS)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.STATUS, CompanyMembershipInvitationStatus.CANCELED.name)
            .setNull(COMPANY_MEMBERSHIP_INVITATIONS.TOKEN_DIGEST)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.CANCELED_BY_ACCOUNT_ID, command.canceledByAccountId)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.CANCELED_AT, command.canceledAt)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.COMPLETED_AT, command.canceledAt)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.VERSION, COMPANY_MEMBERSHIP_INVITATIONS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIP_INVITATIONS.UPDATED_AT, command.canceledAt)
            .where(COMPANY_MEMBERSHIP_INVITATIONS.ID.eq(command.invitationId))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.VERSION.eq(command.expectedVersion))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
            .execute()
            .closingPendingDeliveries(command.invitationId)

    override fun expireIfDue(
        invitationId: Long,
        expectedVersion: Long,
        now: OffsetDateTime,
    ): Boolean =
        dsl
            .update(COMPANY_MEMBERSHIP_INVITATIONS)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.STATUS, CompanyMembershipInvitationStatus.EXPIRED.name)
            .setNull(COMPANY_MEMBERSHIP_INVITATIONS.TOKEN_DIGEST)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.COMPLETED_AT, now)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.VERSION, COMPANY_MEMBERSHIP_INVITATIONS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIP_INVITATIONS.UPDATED_AT, now)
            .where(COMPANY_MEMBERSHIP_INVITATIONS.ID.eq(invitationId))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.VERSION.eq(expectedVersion))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.EXPIRES_AT.le(now))
            .execute()
            .closingPendingDeliveries(invitationId)

    override fun decline(command: CompanyMembershipInvitationDeclineCommand): Boolean =
        dsl
            .update(COMPANY_MEMBERSHIP_INVITATIONS)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.STATUS, CompanyMembershipInvitationStatus.DECLINED.name)
            .setNull(COMPANY_MEMBERSHIP_INVITATIONS.TOKEN_DIGEST)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.DECLINED_BY_ACCOUNT_ID, command.accountId)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.DECLINED_AT, command.declinedAt)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.COMPLETED_AT, command.declinedAt)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.VERSION, COMPANY_MEMBERSHIP_INVITATIONS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIP_INVITATIONS.UPDATED_AT, command.declinedAt)
            .where(COMPANY_MEMBERSHIP_INVITATIONS.ID.eq(command.invitationId))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.VERSION.eq(command.expectedVersion))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
            .execute()
            .closingPendingDeliveries(command.invitationId)

    override fun accept(command: CompanyMembershipInvitationAcceptCommand): Boolean =
        dsl
            .update(COMPANY_MEMBERSHIP_INVITATIONS)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.STATUS, CompanyMembershipInvitationStatus.ACCEPTED.name)
            .setNull(COMPANY_MEMBERSHIP_INVITATIONS.TOKEN_DIGEST)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.APPLIED_POSITION_ID, command.positionId)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.APPLIED_MEMBERSHIP_ID, command.membershipId)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.ACCEPTED_BY_ACCOUNT_ID, command.accountId)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.ACCEPTED_AT, command.acceptedAt)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.COMPLETED_AT, command.acceptedAt)
            .set(COMPANY_MEMBERSHIP_INVITATIONS.VERSION, COMPANY_MEMBERSHIP_INVITATIONS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIP_INVITATIONS.UPDATED_AT, command.acceptedAt)
            .where(COMPANY_MEMBERSHIP_INVITATIONS.ID.eq(command.invitationId))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.VERSION.eq(command.expectedVersion))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
            .execute()
            .closingPendingDeliveries(command.invitationId)

    override fun cancelOtherPending(
        accountId: Long,
        normalizedEmail: String,
        excludedInvitationId: Long?,
        completedAt: OffsetDateTime,
    ): Int {
        var condition =
            COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name).and(
                COMPANY_MEMBERSHIP_INVITATIONS.INVITED_ACCOUNT_ID
                    .eq(accountId)
                    .or(
                        COMPANY_MEMBERSHIP_INVITATIONS.INVITED_ACCOUNT_ID.isNull
                            .and(COMPANY_MEMBERSHIP_INVITATIONS.INVITED_EMAIL.eq(normalizedEmail)),
                    ),
            )
        excludedInvitationId?.let { condition = condition.and(COMPANY_MEMBERSHIP_INVITATIONS.ID.ne(it)) }
        val canceledIds =
            dsl
                .update(COMPANY_MEMBERSHIP_INVITATIONS)
                .set(COMPANY_MEMBERSHIP_INVITATIONS.STATUS, CompanyMembershipInvitationStatus.CANCELED.name)
                .setNull(COMPANY_MEMBERSHIP_INVITATIONS.TOKEN_DIGEST)
                .set(COMPANY_MEMBERSHIP_INVITATIONS.CANCELED_AT, completedAt)
                .set(COMPANY_MEMBERSHIP_INVITATIONS.COMPLETED_AT, completedAt)
                .set(COMPANY_MEMBERSHIP_INVITATIONS.VERSION, COMPANY_MEMBERSHIP_INVITATIONS.VERSION.plus(1L))
                .set(COMPANY_MEMBERSHIP_INVITATIONS.UPDATED_AT, completedAt)
                .where(condition)
                .returning(COMPANY_MEMBERSHIP_INVITATIONS.ID)
                .fetch { requireNotNull(it.id) }
        closePendingDeliveries(canceledIds)
        return canceledIds.size
    }

    override fun cancelPendingByCompany(
        companyId: Long,
        canceledByAccountId: Long,
        completedAt: OffsetDateTime,
    ): Int = cancelPending(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.eq(companyId), canceledByAccountId, completedAt)

    override fun cancelPendingByCompanyForRecipients(
        companyId: Long,
        accountIds: Set<Long>,
        normalizedEmails: Set<String>,
        canceledByAccountId: Long,
        completedAt: OffsetDateTime,
    ): Int {
        if (accountIds.isEmpty() && normalizedEmails.isEmpty()) return 0
        return cancelPending(
            invitationRecipientsScope(companyId, accountIds, normalizedEmails),
            canceledByAccountId,
            completedAt,
        )
    }

    private fun cancelPending(
        scope: Condition,
        canceledByAccountId: Long,
        completedAt: OffsetDateTime,
    ): Int {
        val canceledIds =
            dsl
                .update(COMPANY_MEMBERSHIP_INVITATIONS)
                .set(COMPANY_MEMBERSHIP_INVITATIONS.STATUS, CompanyMembershipInvitationStatus.CANCELED.name)
                .setNull(COMPANY_MEMBERSHIP_INVITATIONS.TOKEN_DIGEST)
                .set(COMPANY_MEMBERSHIP_INVITATIONS.CANCELED_BY_ACCOUNT_ID, canceledByAccountId)
                .set(COMPANY_MEMBERSHIP_INVITATIONS.CANCELED_AT, completedAt)
                .set(COMPANY_MEMBERSHIP_INVITATIONS.COMPLETED_AT, completedAt)
                .set(COMPANY_MEMBERSHIP_INVITATIONS.VERSION, COMPANY_MEMBERSHIP_INVITATIONS.VERSION.plus(1L))
                .set(COMPANY_MEMBERSHIP_INVITATIONS.UPDATED_AT, completedAt)
                .where(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
                .and(scope)
                .returning(COMPANY_MEMBERSHIP_INVITATIONS.ID)
                .fetch { requireNotNull(it.id) }
        closePendingDeliveries(canceledIds)
        return canceledIds.size
    }

    /** 초대 한 건이 실제로 끝났을 때만 대기 중인 메일 기록을 닫고, 끝났는지를 돌려준다. */
    private fun Int.closingPendingDeliveries(invitationId: Long): Boolean {
        if (this != 1) return false
        closePendingDeliveries(listOf(invitationId))
        return true
    }

    /** 끝난 초대의 메일 중 아직 보내기 시작하지 않은 것을 함께 닫아 발송 대기로 남지 않게 한다. */
    private fun closePendingDeliveries(invitationIds: List<Long>) {
        if (invitationIds.isEmpty()) return
        dsl
            .update(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES)
            .set(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS, CompanyMembershipInvitationMailStatus.SUPERSEDED.name)
            .where(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.INVITATION_ID.`in`(invitationIds))
            .and(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS.eq(CompanyMembershipInvitationMailStatus.PENDING.name))
            .execute()
    }

    override fun replacePermissions(
        invitationId: Long,
        permissions: Set<CompanyPermission>,
        createdAt: OffsetDateTime,
    ) {
        dsl
            .deleteFrom(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS)
            .where(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.INVITATION_ID.eq(invitationId))
            .execute()
        if (permissions.isNotEmpty()) {
            dsl
                .batch(
                    permissions
                        .sortedBy(CompanyPermission::name)
                        .map { permission ->
                            dsl
                                .insertInto(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS)
                                .set(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.INVITATION_ID, invitationId)
                                .set(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.PERMISSION_CODE, permission.name)
                                .set(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.CREATED_AT, createdAt)
                        },
                ).execute()
        }
    }

    override fun insertDelivery(
        invitationId: Long,
        deliveryVersion: Long,
        requestedAt: OffsetDateTime,
    ) {
        dsl
            .insertInto(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES)
            .set(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.INVITATION_ID, invitationId)
            .set(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.DELIVERY_VERSION, deliveryVersion)
            .set(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS, CompanyMembershipInvitationMailStatus.PENDING.name)
            .set(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.REQUESTED_AT, requestedAt)
            .execute()
    }

    override fun supersedePendingDeliveries(
        invitationId: Long,
        excludedDeliveryVersion: Long,
    ): Int =
        dsl
            .update(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES)
            .set(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS, CompanyMembershipInvitationMailStatus.SUPERSEDED.name)
            .where(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.INVITATION_ID.eq(invitationId))
            .and(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.DELIVERY_VERSION.ne(excludedDeliveryVersion))
            .and(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS.eq(CompanyMembershipInvitationMailStatus.PENDING.name))
            .execute()

    override fun claimDelivery(
        invitationId: Long,
        deliveryVersion: Long,
        claimedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES)
            .set(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS, CompanyMembershipInvitationMailStatus.SENDING.name)
            .set(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.CLAIMED_AT, claimedAt)
            .where(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.INVITATION_ID.eq(invitationId))
            .and(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.DELIVERY_VERSION.eq(deliveryVersion))
            .and(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS.eq(CompanyMembershipInvitationMailStatus.PENDING.name))
            .andExists(
                dsl
                    .selectOne()
                    .from(COMPANY_MEMBERSHIP_INVITATIONS)
                    .where(COMPANY_MEMBERSHIP_INVITATIONS.ID.eq(invitationId))
                    .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
                    .and(COMPANY_MEMBERSHIP_INVITATIONS.DELIVERY_VERSION.eq(deliveryVersion)),
            ).execute() == 1

    override fun completeDelivery(
        invitationId: Long,
        deliveryVersion: Long,
        status: CompanyMembershipInvitationMailStatus,
        completedAt: OffsetDateTime,
    ): Boolean {
        require(status == CompanyMembershipInvitationMailStatus.SENT || status == CompanyMembershipInvitationMailStatus.FAILED)
        return dsl
            .update(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES)
            .set(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS, status.name)
            .apply {
                if (status == CompanyMembershipInvitationMailStatus.SENT) {
                    set(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.SENT_AT, completedAt)
                } else {
                    set(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.FAILED_AT, completedAt)
                }
            }.where(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.INVITATION_ID.eq(invitationId))
            .and(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.DELIVERY_VERSION.eq(deliveryVersion))
            .and(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS.eq(CompanyMembershipInvitationMailStatus.SENDING.name))
            .execute() == 1
    }

    override fun insertHandoff(command: CompanyMembershipInvitationHandoffInsertCommand): CompanyMembershipInvitationHandoffRecord {
        val id =
            dsl
                .insertInto(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS)
                .set(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.HANDOFF_DIGEST, command.handoffDigest)
                .set(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.INVITATION_ID, command.invitationId)
                .set(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.INVITATION_DELIVERY_VERSION, command.invitationDeliveryVersion)
                .set(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.EXPIRES_AT, command.expiresAt)
                .set(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.CREATED_AT, command.createdAt)
                .returning(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.ID)
                .fetchOne(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.ID)
                ?: throw persistenceError("초대 handoff 저장 결과가 없습니다.")
        return findHandoffById(id) ?: throw persistenceError("저장한 초대 handoff를 읽을 수 없습니다.")
    }

    override fun findHandoffByDigest(handoffDigest: String): CompanyMembershipInvitationHandoffRecord? =
        dsl
            .selectFrom(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS)
            .where(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.HANDOFF_DIGEST.eq(handoffDigest))
            .fetchOne()
            ?.let(::toHandoff)

    override fun findHandoffByDigestForUpdate(handoffDigest: String): CompanyMembershipInvitationHandoffRecord? =
        dsl
            .selectFrom(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS)
            .where(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.HANDOFF_DIGEST.eq(handoffDigest))
            .forUpdate()
            .fetchOne()
            ?.let(::toHandoff)

    override fun consumeHandoff(
        handoffId: Long,
        consumedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS)
            .set(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.CONSUMED_AT, consumedAt)
            .where(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.ID.eq(handoffId))
            .and(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.CONSUMED_AT.isNull)
            .execute() == 1

    private fun findHandoffById(id: Long): CompanyMembershipInvitationHandoffRecord? =
        dsl
            .selectFrom(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS)
            .where(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.ID.eq(id))
            .fetchOne()
            ?.let(::toHandoff)

    private fun selectBase() =
        dsl
            .select(
                COMPANY_MEMBERSHIP_INVITATIONS.asterisk(),
                COMPANIES.COMPANY_NAME,
                COMPANIES.BUSINESS_NUMBER,
                inviter.NAME,
                requestedPosition.NAME,
            ).from(COMPANY_MEMBERSHIP_INVITATIONS)
            .join(COMPANIES)
            .on(COMPANIES.ID.eq(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID))
            .join(inviter)
            .on(inviter.ID.eq(COMPANY_MEMBERSHIP_INVITATIONS.INVITED_BY_ACCOUNT_ID))
            .leftJoin(requestedPosition)
            .on(requestedPosition.ID.eq(COMPANY_MEMBERSHIP_INVITATIONS.REQUESTED_POSITION_ID))
            .and(requestedPosition.COMPANY_ID.eq(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID))

    private fun toRecord(record: Record): CompanyMembershipInvitationRecord {
        val id = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.ID])
        val deliveryVersion = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.DELIVERY_VERSION])
        return toRecord(record, loadPermissions(id), loadDeliveryStatus(id, deliveryVersion))
    }

    private fun toRecord(
        record: Record,
        permissions: Set<CompanyPermission>,
        deliveryStatus: CompanyMembershipInvitationMailStatus,
    ): CompanyMembershipInvitationRecord {
        val id = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.ID])
        val deliveryVersion = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.DELIVERY_VERSION])
        return try {
            CompanyMembershipInvitationRecord(
                id = id,
                companyId = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID]),
                companyName = requireNotNull(record[COMPANIES.COMPANY_NAME]),
                companyBusinessNumber = requireNotNull(record[COMPANIES.BUSINESS_NUMBER]),
                invitedEmail = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.INVITED_EMAIL]),
                invitedAccountId = record[COMPANY_MEMBERSHIP_INVITATIONS.INVITED_ACCOUNT_ID],
                inviteeDisplayName = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.INVITEE_DISPLAY_NAME]),
                invitedByAccountId = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.INVITED_BY_ACCOUNT_ID]),
                inviterName = record[inviter.NAME],
                representative = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.REPRESENTATIVE]),
                requestedPositionId = record[COMPANY_MEMBERSHIP_INVITATIONS.REQUESTED_POSITION_ID],
                requestedPositionName = record[requestedPosition.NAME],
                proposedPositionName = record[COMPANY_MEMBERSHIP_INVITATIONS.PROPOSED_POSITION_NAME],
                message = record[COMPANY_MEMBERSHIP_INVITATIONS.MESSAGE],
                permissions = permissions,
                status = CompanyMembershipInvitationStatus.valueOf(requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.STATUS])),
                version = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.VERSION]),
                deliveryVersion = deliveryVersion,
                deliveryStatus = deliveryStatus,
                expiresAt = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.EXPIRES_AT]),
                appliedPositionId = record[COMPANY_MEMBERSHIP_INVITATIONS.APPLIED_POSITION_ID],
                appliedMembershipId = record[COMPANY_MEMBERSHIP_INVITATIONS.APPLIED_MEMBERSHIP_ID],
                createdAt = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.CREATED_AT]),
                updatedAt = requireNotNull(record[COMPANY_MEMBERSHIP_INVITATIONS.UPDATED_AT]),
                completedAt = record[COMPANY_MEMBERSHIP_INVITATIONS.COMPLETED_AT],
            )
        } catch (exception: Exception) {
            throw persistenceError("저장된 회사 초대가 계약과 일치하지 않습니다. invitationId=$id", exception)
        }
    }

    private fun loadPermissions(invitationId: Long): Set<CompanyPermission> =
        dsl
            .select(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.PERMISSION_CODE)
            .from(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS)
            .where(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.INVITATION_ID.eq(invitationId))
            .fetch(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.PERMISSION_CODE)
            .filterNotNull()
            .mapTo(linkedSetOf(), CompanyPermission::valueOf)

    /** 페이지 크기와 관계없이 표시할 권한을 한 번에 읽어 초대마다 DB를 다시 조회하지 않게 한다. */
    private fun loadPermissions(invitationIds: List<Long>): Map<Long, Set<CompanyPermission>> {
        if (invitationIds.isEmpty()) return emptyMap()
        val result = invitationIds.associateWithTo(linkedMapOf()) { linkedSetOf<CompanyPermission>() }
        dsl
            .select(
                COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.INVITATION_ID,
                COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.PERMISSION_CODE,
            ).from(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS)
            .where(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.INVITATION_ID.`in`(invitationIds))
            .fetch()
            .forEach { row ->
                val id = requireNotNull(row[COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.INVITATION_ID])
                val code = requireNotNull(row[COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.PERMISSION_CODE])
                result.getValue(id).add(CompanyPermission.valueOf(code))
            }
        return result
    }

    /** 각 초대의 현재 발송 번호에 해당하는 상태를 목록 전체에 대해 한 번에 읽는다. */
    private fun loadCurrentDeliveryStatuses(invitationIds: List<Long>): Map<Long, CompanyMembershipInvitationMailStatus> {
        if (invitationIds.isEmpty()) return emptyMap()
        return dsl
            .select(
                COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.INVITATION_ID,
                COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS,
            ).from(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES)
            .join(COMPANY_MEMBERSHIP_INVITATIONS)
            .on(COMPANY_MEMBERSHIP_INVITATIONS.ID.eq(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.INVITATION_ID))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.DELIVERY_VERSION.eq(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.DELIVERY_VERSION))
            .where(COMPANY_MEMBERSHIP_INVITATIONS.ID.`in`(invitationIds))
            .fetchMap(
                COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.INVITATION_ID,
                COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS,
            ).entries
            .associate { (invitationId, status) ->
                requireNotNull(invitationId) to CompanyMembershipInvitationMailStatus.valueOf(requireNotNull(status))
            }
    }

    private fun loadDeliveryStatus(
        invitationId: Long,
        deliveryVersion: Long,
    ): CompanyMembershipInvitationMailStatus =
        dsl
            .select(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS)
            .from(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES)
            .where(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.INVITATION_ID.eq(invitationId))
            .and(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.DELIVERY_VERSION.eq(deliveryVersion))
            .fetchOne(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.STATUS)
            ?.let(CompanyMembershipInvitationMailStatus::valueOf)
            ?: throw persistenceError("회사 초대 메일 delivery가 없습니다. invitationId=$invitationId, version=$deliveryVersion")

    private fun toHandoff(record: CompanyMembershipInvitationHandoffsRecord) =
        CompanyMembershipInvitationHandoffRecord(
            id = requireNotNull(record.id),
            invitationId = requireNotNull(record.invitationId),
            invitationDeliveryVersion = requireNotNull(record.invitationDeliveryVersion),
            expiresAt = requireNotNull(record.expiresAt),
            consumedAt = record.consumedAt,
        )

    private fun DataIntegrityViolationException.constraintName(): String? =
        generateSequence<Throwable>(this) { it.cause }
            .filterIsInstance<PSQLException>()
            .firstOrNull()
            ?.serverErrorMessage
            ?.constraint

    private fun persistenceError(
        message: String,
        cause: Throwable? = null,
    ): MateException = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message).also { cause?.let(it::initCause) }

    private companion object {
        const val PENDING_COMPANY_EMAIL_CONSTRAINT = "uq_company_membership_invitations_pending_company_email"
    }
}
