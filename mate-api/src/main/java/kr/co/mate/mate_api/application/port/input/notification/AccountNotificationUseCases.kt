package kr.co.mate.mate_api.application.port.input.notification

import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import java.time.OffsetDateTime

interface AccountNotificationUseCase {
    fun findPage(query: MyAccountNotificationPageQuery): AccountNotificationPageResult

    fun markRead(command: MarkAccountNotificationReadCommand): AccountNotificationResult
}

data class MyAccountNotificationPageQuery(
    val accountId: Long,
    val page: Int,
    val size: Int,
    val unreadOnly: Boolean,
)

data class MarkAccountNotificationReadCommand(
    val accountId: Long,
    val notificationId: Long,
)

data class AccountNotificationPageResult(
    val content: List<AccountNotificationResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val unreadCount: Long,
) {
    val totalPages: Int = if (totalElements == 0L) 0 else ((totalElements + size - 1) / size).toInt()
}

data class AccountNotificationResult(
    val notificationId: Long,
    val type: AccountNotificationType,
    val resourceId: Long,
    val createdAt: OffsetDateTime,
    val readAt: OffsetDateTime?,
)
