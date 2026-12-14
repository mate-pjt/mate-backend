package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.application.port.out.bid.noticeevent.BidNoticeAlertEventDispatchPort
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventDispatchCommand
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.result.BidNoticeAlertEventDispatchResult
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeAlertEventsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BID_NOTICE_ALERTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_NOTIFICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ALERT_EVENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_USER_PUBLICATIONS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 공개된 공고의 미전달 사건을 현재 유효한 등록 계정의 알림으로 저장하고 전달 완료 시각을 기록한다. */
@Repository
class BidNoticeAlertEventDispatchPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeAlertEventDispatchPort {
    override fun dispatch(command: BidNoticeAlertEventDispatchCommand): BidNoticeAlertEventDispatchResult {
        val targetNoticeIds = command.targetBidNoticeIds.distinct().sorted()

        // 사건 생성과 공개 처리가 엇갈려도 같은 공고부터 기다리도록 공고 ID가 작은 순서로 먼저 잠근다.
        val activeNoticeIds = lockActiveTargetNotices(targetNoticeIds)
        val publishedNoticeIds = findPublishedNoticeIds(activeNoticeIds)
        if (publishedNoticeIds.isEmpty()) return BidNoticeAlertEventDispatchResult(0)

        // 공개된 공고에서 아직 끝내지 않은 사건을 ID 순서로 잠가 같은 사건을 두 번 전달하지 않게 한다.
        val events = lockUndispatchedEvents(publishedNoticeIds)
        if (events.isEmpty()) return BidNoticeAlertEventDispatchResult(0)

        // 등록 행을 계정과 공고 순서로 잠근 뒤 현재 해제 여부와 사건 발견 시각을 함께 확인한다.
        val alerts = lockAlerts(events.mapNotNull { it.followedBidNoticeId }.toSet())
        val activeAccountIds = findActiveAccountIds(alerts.mapNotNull { it.accountId }.toSet())
        val alertsByNotice = alerts.groupBy { requireNotNull(it.bidNoticeId) }
        val notifications =
            events.flatMap { event ->
                alertsByNotice
                    .get(requireNotNull(event.followedBidNoticeId))
                    .orEmpty()
                    .asSequence()
                    .filter { alert ->
                        alert.accountId in activeAccountIds &&
                            alert.disabledAt == null &&
                            requireNotNull(alert.registeredAt) <= requireNotNull(event.detectedAt)
                    }.map { alert -> Notification(event, requireNotNull(alert.accountId)) }
                    .toList()
            }
        insertNotifications(notifications, command)
        markDispatched(events, command)
        return BidNoticeAlertEventDispatchResult(events.size)
    }

    private fun lockActiveTargetNotices(targetNoticeIds: List<Long>): Set<Long> =
        dsl
            .select(BID_NOTICES.ID)
            .from(BID_NOTICES)
            .where(BID_NOTICES.ID.`in`(targetNoticeIds))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .orderBy(BID_NOTICES.ID.asc())
            .forUpdate()
            .fetch(BID_NOTICES.ID)
            .filterNotNull()
            .toSet()

    private fun findPublishedNoticeIds(targetNoticeIds: Set<Long>): Set<Long> =
        dsl
            .select(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID)
            .from(BID_NOTICE_USER_PUBLICATIONS)
            .where(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID.`in`(targetNoticeIds))
            .fetch(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID)
            .filterNotNull()
            .toSet()

    private fun lockUndispatchedEvents(targetNoticeIds: Set<Long>): List<BidNoticeAlertEventsRecord> =
        dsl
            .selectFrom(BID_NOTICE_ALERT_EVENTS)
            .where(BID_NOTICE_ALERT_EVENTS.TARGET_BID_NOTICE_ID.`in`(targetNoticeIds))
            .and(BID_NOTICE_ALERT_EVENTS.DISPATCHED_AT.isNull)
            .orderBy(BID_NOTICE_ALERT_EVENTS.ID.asc())
            .forUpdate()
            .fetch()

    private fun lockAlerts(followedNoticeIds: Set<Long>) =
        dsl
            .selectFrom(ACCOUNT_BID_NOTICE_ALERTS)
            .where(ACCOUNT_BID_NOTICE_ALERTS.BID_NOTICE_ID.`in`(followedNoticeIds))
            .orderBy(ACCOUNT_BID_NOTICE_ALERTS.ACCOUNT_ID.asc(), ACCOUNT_BID_NOTICE_ALERTS.BID_NOTICE_ID.asc())
            .forUpdate()
            .fetch()

    private fun findActiveAccountIds(accountIds: Set<Long>): Set<Long> =
        dsl
            .select(ACCOUNTS.ID)
            .from(ACCOUNTS)
            .where(ACCOUNTS.ID.`in`(accountIds))
            .and(ACCOUNTS.STATUS.eq("ACTIVE"))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .and(
                DSL.condition(
                    "NOT EXISTS (SELECT 1 FROM account_notification_settings s WHERE s.account_id = {0} AND s.detail_alerts_enabled = false)",
                    ACCOUNTS.ID,
                ),
            ).fetch(ACCOUNTS.ID)
            .filterNotNull()
            .toSet()

    /** 모든 사건과 수신 계정을 하나의 저장 목록으로 펼쳐 같은 계정의 같은 사건은 최초 알림을 유지한다. */
    private fun insertNotifications(
        notifications: List<Notification>,
        command: BidNoticeAlertEventDispatchCommand,
    ) {
        if (notifications.isEmpty()) return
        val counts =
            dsl
                .batch(
                    notifications.map { notification ->
                        val event = notification.event
                        dsl
                            .insertInto(ACCOUNT_NOTIFICATIONS)
                            .set(ACCOUNT_NOTIFICATIONS.ACCOUNT_ID, notification.accountId)
                            .set(ACCOUNT_NOTIFICATIONS.TYPE, notificationType(requireNotNull(event.eventType)).name)
                            .set(ACCOUNT_NOTIFICATIONS.RESOURCE_ID, event.targetBidNoticeId)
                            .set(ACCOUNT_NOTIFICATIONS.DEDUPLICATION_KEY, event.deduplicationKey)
                            .set(ACCOUNT_NOTIFICATIONS.TITLE_SNAPSHOT, event.titleSnapshot)
                            .set(ACCOUNT_NOTIFICATIONS.BODY_SNAPSHOT, event.bodySnapshot)
                            .set(ACCOUNT_NOTIFICATIONS.ACTION_PATH_SNAPSHOT, event.actionPathSnapshot)
                            .set(ACCOUNT_NOTIFICATIONS.CREATED_AT, command.dispatchedAt)
                            .set(
                                ACCOUNT_NOTIFICATIONS.AVAILABLE_AT,
                                AccountNotificationAvailableAt.field(notification.accountId, command.dispatchedAt),
                            ).onConflict(ACCOUNT_NOTIFICATIONS.ACCOUNT_ID, ACCOUNT_NOTIFICATIONS.DEDUPLICATION_KEY)
                            .doNothing()
                    },
                ).execute()
        check(counts.all { it == 0 || it == 1 }) { "공고 알림 저장 행 수를 해석할 수 없습니다." }
    }

    /** 수신자가 없어도 잠근 모든 사건에 같은 완료 시각을 기록하며, 다른 처리가 상태를 바꿨으면 전체 작업을 실패시킨다. */
    private fun markDispatched(
        events: List<BidNoticeAlertEventsRecord>,
        command: BidNoticeAlertEventDispatchCommand,
    ) {
        val eventIds = events.map { requireNotNull(it.id) }
        val updated =
            dsl
                .update(BID_NOTICE_ALERT_EVENTS)
                .set(BID_NOTICE_ALERT_EVENTS.DISPATCHED_AT, command.dispatchedAt)
                .where(BID_NOTICE_ALERT_EVENTS.ID.`in`(eventIds))
                .and(BID_NOTICE_ALERT_EVENTS.DISPATCHED_AT.isNull)
                .execute()
        check(updated == eventIds.size) { "공고 사건 전달 완료 행 수가 잠근 사건 수와 다릅니다." }
    }

    /** 저장된 사건 종류를 계정 알림의 대응 종류로 정확히 바꾸고 알 수 없는 값은 전달하지 않는다. */
    private fun notificationType(eventType: String): AccountNotificationType =
        when (eventType) {
            "CORRECTED" -> AccountNotificationType.BID_NOTICE_CORRECTED
            "CANCELLED" -> AccountNotificationType.BID_NOTICE_CANCELLED
            "REANNOUNCED" -> AccountNotificationType.BID_NOTICE_REANNOUNCED
            "RESULT_COMPLETED" -> AccountNotificationType.BID_NOTICE_RESULT_COMPLETED
            else -> error("지원하지 않는 공고 사건 종류입니다. eventType=$eventType")
        }

    private data class Notification(
        val event: BidNoticeAlertEventsRecord,
        val accountId: Long,
    )
}
