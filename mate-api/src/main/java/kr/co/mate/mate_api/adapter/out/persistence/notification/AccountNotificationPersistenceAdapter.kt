package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationMarkReadCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadModel
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadQuery
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationRecord
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountNotificationsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_NOTIFICATIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 알림 원인과 사건별 중복 제거 key, 발송 당시 표시 snapshot, 읽음 시각을 저장·조회한다. */
@Repository
class AccountNotificationPersistenceAdapter(
    private val dsl: DSLContext,
) : AccountNotificationPort {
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
                        .onConflictDoNothing()
                },
            ).execute()
    }

    override fun findPage(query: AccountNotificationPageReadQuery): AccountNotificationPageReadModel {
        var condition = ACCOUNT_NOTIFICATIONS.ACCOUNT_ID.eq(query.accountId)
        if (query.unreadOnly) condition = condition.and(ACCOUNT_NOTIFICATIONS.READ_AT.isNull)
        val total = dsl.fetchCount(ACCOUNT_NOTIFICATIONS, condition).toLong()
        val unreadCount =
            dsl
                .fetchCount(
                    ACCOUNT_NOTIFICATIONS,
                    ACCOUNT_NOTIFICATIONS.ACCOUNT_ID.eq(query.accountId).and(ACCOUNT_NOTIFICATIONS.READ_AT.isNull),
                ).toLong()
        val content =
            dsl
                .selectFrom(ACCOUNT_NOTIFICATIONS)
                .where(condition)
                .orderBy(ACCOUNT_NOTIFICATIONS.CREATED_AT.desc(), ACCOUNT_NOTIFICATIONS.ID.desc())
                .limit(query.size)
                .offset(query.page * query.size)
                .fetch(::toRecord)
        return AccountNotificationPageReadModel(content, total, unreadCount)
    }

    override fun findById(notificationId: Long): AccountNotificationRecord? =
        dsl
            .selectFrom(ACCOUNT_NOTIFICATIONS)
            .where(ACCOUNT_NOTIFICATIONS.ID.eq(notificationId))
            .fetchOne(::toRecord)

    override fun markRead(command: AccountNotificationMarkReadCommand): Boolean =
        dsl
            .update(ACCOUNT_NOTIFICATIONS)
            .set(ACCOUNT_NOTIFICATIONS.READ_AT, command.readAt)
            .where(ACCOUNT_NOTIFICATIONS.ID.eq(command.notificationId))
            .and(ACCOUNT_NOTIFICATIONS.ACCOUNT_ID.eq(command.accountId))
            .and(ACCOUNT_NOTIFICATIONS.READ_AT.isNull)
            .execute() == 1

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
