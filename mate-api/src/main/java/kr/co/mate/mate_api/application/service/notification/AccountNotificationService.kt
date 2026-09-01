package kr.co.mate.mate_api.application.service.notification

import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationPageResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationUnreadCountResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationUseCase
import kr.co.mate.mate_api.application.port.input.notification.MarkAccountNotificationReadCommand
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationUnreadCountQuery
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationMarkReadCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadQuery
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.AccountNotificationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

@Service
@Transactional(readOnly = true)
class AccountNotificationService(
    private val accounts: AccountPort,
    private val notifications: AccountNotificationPort,
    private val clock: Clock,
) : AccountNotificationUseCase {
    override fun findUnreadCount(query: MyAccountNotificationUnreadCountQuery): AccountNotificationUnreadCountResult {
        requireActiveAccount(query.accountId)
        return AccountNotificationUnreadCountResult(notifications.countUnread(query.accountId))
    }

    override fun findPage(query: MyAccountNotificationPageQuery): AccountNotificationPageResult {
        requireActiveAccount(query.accountId)
        if (query.page < 0 || query.size !in 1..100) invalidInput()
        val page = notifications.findPage(AccountNotificationPageReadQuery(query.accountId, query.page, query.size, query.unreadOnly))
        return AccountNotificationPageResult(
            page.content.map { it.toResult() },
            query.page,
            query.size,
            page.totalElements,
            page.unreadCount,
        )
    }

    @Transactional
    override fun markRead(command: MarkAccountNotificationReadCommand): AccountNotificationResult {
        requireActiveAccount(command.accountId)
        if (command.notificationId <= 0L) invalidInput()
        val current = notifications.findById(command.notificationId)?.takeIf { it.accountId == command.accountId } ?: notFound()
        if (current.readAt != null) return current.toResult()
        val readAt = OffsetDateTime.now(clock)
        notifications.markRead(AccountNotificationMarkReadCommand(current.id, command.accountId, readAt))
        return (notifications.findById(current.id)?.takeIf { it.accountId == command.accountId } ?: notFound()).toResult()
    }

    private fun requireActiveAccount(accountId: Long) {
        val account = accounts.findById(accountId) ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (account.status != AccountStatus.ACTIVE || account.deletedAt != null) {
            throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        }
    }

    private fun AccountNotificationRecord.toResult() =
        AccountNotificationResult(id, type, resourceId, titleSnapshot, bodySnapshot, actionPathSnapshot, createdAt, readAt)

    private fun notFound(): Nothing = throw MateException(AccountNotificationErrorCode.NOTIFICATION_NOT_FOUND)

    private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
}
