package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationDeleteAllCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationDeleteSelectedCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationMarkReadCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadModel
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadQuery
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationRecord
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountNotificationsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_NOTIFICATIONS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 알림 원인과 사건별 중복 제거 key, 발송 당시 표시 snapshot, 읽음 시각과 미확인 수를 저장·조회한다. */
@Repository
class AccountNotificationPersistenceAdapter(
    private val dsl: DSLContext,
) : AccountNotificationPort {
    /** accountId와 미확인 조건을 함께 사용하고 PostgreSQL count를 Long으로 직접 받아 현재 DB 행을 정확히 집계한다. */
    override fun countUnread(
        accountId: Long,
        now: OffsetDateTime,
    ): Long = countRows(visibleForAccount(accountId, now).and(ACCOUNT_NOTIFICATIONS.READ_AT.isNull))

    /** 같은 계정·사건 key의 중복 요청은 무시해 최초 저장된 표시 snapshot과 생성 시각을 보존한다. */
    override fun insert(command: AccountNotificationInsertCommand) {
        if (command.accountIds.isEmpty()) return
        dsl
            .batch(
                command.accountIds.distinct().map { accountId ->
                    dsl
                        .insertInto(ACCOUNT_NOTIFICATIONS)
                        .set(ACCOUNT_NOTIFICATIONS.ACCOUNT_ID, accountId)
                        .set(ACCOUNT_NOTIFICATIONS.TYPE, command.type.name)
                        .set(ACCOUNT_NOTIFICATIONS.RESOURCE_ID, command.resourceId)
                        .set(ACCOUNT_NOTIFICATIONS.DEDUPLICATION_KEY, command.deduplicationKey)
                        .set(ACCOUNT_NOTIFICATIONS.TITLE_SNAPSHOT, command.titleSnapshot)
                        .set(ACCOUNT_NOTIFICATIONS.BODY_SNAPSHOT, command.bodySnapshot)
                        .set(ACCOUNT_NOTIFICATIONS.ACTION_PATH_SNAPSHOT, command.actionPathSnapshot)
                        .set(ACCOUNT_NOTIFICATIONS.CREATED_AT, command.createdAt)
                        .set(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT, AccountNotificationAvailableAt.field(accountId, command.createdAt))
                        .onConflictDoNothing()
                },
            ).execute()
    }

    override fun findPage(query: AccountNotificationPageReadQuery): AccountNotificationPageReadModel {
        var condition = visibleForAccount(query.accountId, query.now)
        if (query.unreadOnly) condition = condition.and(ACCOUNT_NOTIFICATIONS.READ_AT.isNull)
        val total = countRows(condition)
        val unreadCount = countUnread(query.accountId, query.now)
        val content =
            dsl
                .selectFrom(ACCOUNT_NOTIFICATIONS)
                .where(condition)
                .orderBy(ACCOUNT_NOTIFICATIONS.CREATED_AT.desc(), ACCOUNT_NOTIFICATIONS.ID.desc())
                .limit(query.size)
                .offset(query.page.toLong() * query.size)
                .fetch(::toRecord)
        return AccountNotificationPageReadModel(content, total, unreadCount)
    }

    /** PostgreSQL aggregate를 Int 중간 변환 없이 Long으로 읽어 모든 알림 집계가 같은 숫자 계약을 사용하게 한다. */
    private fun countRows(condition: Condition): Long {
        val rowCount = DSL.count(ACCOUNT_NOTIFICATIONS.ID).cast(Long::class.java)
        return requireNotNull(
            dsl
                .select(rowCount)
                .from(ACCOUNT_NOTIFICATIONS)
                .where(condition)
                .fetchSingle(rowCount),
        )
    }

    override fun findById(
        notificationId: Long,
        now: OffsetDateTime,
    ): AccountNotificationRecord? =
        dsl
            .selectFrom(ACCOUNT_NOTIFICATIONS)
            .where(ACCOUNT_NOTIFICATIONS.ID.eq(notificationId))
            .and(ACCOUNT_NOTIFICATIONS.DELETED_AT.isNull)
            .and(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT.le(now))
            .fetchOne(::toRecord)

    override fun markRead(command: AccountNotificationMarkReadCommand): Boolean =
        dsl
            .update(ACCOUNT_NOTIFICATIONS)
            .set(ACCOUNT_NOTIFICATIONS.READ_AT, command.readAt)
            .where(ACCOUNT_NOTIFICATIONS.ID.eq(command.notificationId))
            .and(ACCOUNT_NOTIFICATIONS.ACCOUNT_ID.eq(command.accountId))
            .and(ACCOUNT_NOTIFICATIONS.READ_AT.isNull)
            .and(ACCOUNT_NOTIFICATIONS.DELETED_AT.isNull)
            .and(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT.le(command.readAt))
            .execute() == 1

    override fun deleteSelected(command: AccountNotificationDeleteSelectedCommand): Long {
        if (command.notificationIds.isEmpty()) return 0L
        return dsl
            .update(ACCOUNT_NOTIFICATIONS)
            .set(ACCOUNT_NOTIFICATIONS.DELETED_AT, command.deletedAt)
            .where(visibleForAccount(command.accountId, command.deletedAt))
            .and(ACCOUNT_NOTIFICATIONS.ID.`in`(command.notificationIds))
            .execute()
            .toLong()
    }

    override fun deleteAll(command: AccountNotificationDeleteAllCommand): Long =
        dsl
            .update(ACCOUNT_NOTIFICATIONS)
            .set(ACCOUNT_NOTIFICATIONS.DELETED_AT, command.deletedAt)
            .where(visibleForAccount(command.accountId, command.deletedAt))
            .execute()
            .toLong()

    /**
     * 보류 해제는 available_at을 created_at으로 되돌려 보류 표시(available_at > created_at)를 지운다.
     * 이 변경을 DB trigger가 계정 변경 신호로 보내므로, 이미 풀린 행은 다시 대상이 되지 않아 신호도 한 번만 나간다.
     */
    override fun releaseDueHeld(now: OffsetDateTime): Int =
        dsl
            .update(ACCOUNT_NOTIFICATIONS)
            .set(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT, ACCOUNT_NOTIFICATIONS.CREATED_AT)
            .where(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT.gt(ACCOUNT_NOTIFICATIONS.CREATED_AT))
            .and(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT.le(now))
            .execute()

    override fun releaseHeld(accountId: Long): Int =
        dsl
            .update(ACCOUNT_NOTIFICATIONS)
            .set(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT, ACCOUNT_NOTIFICATIONS.CREATED_AT)
            .where(ACCOUNT_NOTIFICATIONS.ACCOUNT_ID.eq(accountId))
            .and(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT.gt(ACCOUNT_NOTIFICATIONS.CREATED_AT))
            .execute()

    /** 소유 계정·미삭제·공개 조건을 같은 SQL에 묶어 조회·읽음·삭제 경합에서 삭제 행과 보류 행의 변경을 막는다. */
    private fun visibleForAccount(
        accountId: Long,
        now: OffsetDateTime,
    ): Condition =
        ACCOUNT_NOTIFICATIONS.ACCOUNT_ID
            .eq(accountId)
            .and(ACCOUNT_NOTIFICATIONS.DELETED_AT.isNull)
            .and(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT.le(now))

    private fun toRecord(record: AccountNotificationsRecord) =
        AccountNotificationRecord(
            id = requireNotNull(record.id),
            accountId = requireNotNull(record.accountId),
            type = AccountNotificationType.valueOf(requireNotNull(record.type)),
            resourceId = requireNotNull(record.resourceId),
            deduplicationKey = requireNotNull(record.deduplicationKey),
            titleSnapshot = record.titleSnapshot,
            bodySnapshot = record.bodySnapshot,
            actionPathSnapshot = record.actionPathSnapshot,
            createdAt = requireNotNull(record.createdAt),
            readAt = record.readAt,
        )
}
