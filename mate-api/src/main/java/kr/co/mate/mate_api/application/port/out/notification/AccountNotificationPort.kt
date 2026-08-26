package kr.co.mate.mate_api.application.port.out.notification

import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import java.time.OffsetDateTime

interface AccountNotificationPort {
    fun insert(command: AccountNotificationInsertCommand)

    fun findPage(query: AccountNotificationPageReadQuery): AccountNotificationPageReadModel

    fun findById(notificationId: Long): AccountNotificationRecord?

    fun markRead(command: AccountNotificationMarkReadCommand): Boolean
}

data class AccountNotificationInsertCommand(
    val accountIds: Set<Long>,
    val type: AccountNotificationType,
    val resourceId: Long,
    val createdAt: OffsetDateTime,
)

data class AccountNotificationPageReadQuery(
    val accountId: Long,
    val page: Int,
    val size: Int,
    val unreadOnly: Boolean,
)

data class AccountNotificationPageReadModel(
    val content: List<AccountNotificationRecord>,
    val totalElements: Long,
    val unreadCount: Long,
)

data class AccountNotificationRecord(
    val id: Long,
    val accountId: Long,
    val type: AccountNotificationType,
    val resourceId: Long,
    val createdAt: OffsetDateTime,
    val readAt: OffsetDateTime?,
)

data class AccountNotificationMarkReadCommand(
    val notificationId: Long,
    val accountId: Long,
    val readAt: OffsetDateTime,
)
