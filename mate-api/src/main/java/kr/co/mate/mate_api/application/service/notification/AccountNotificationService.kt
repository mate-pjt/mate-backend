package kr.co.mate.mate_api.application.service.notification

import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationDeletionResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationDeletionScope
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationPageResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationUnreadCountResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationUseCase
import kr.co.mate.mate_api.application.port.input.notification.DeleteAccountNotificationsCommand
import kr.co.mate.mate_api.application.port.input.notification.MarkAccountNotificationReadCommand
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationUnreadCountQuery
import kr.co.mate.mate_api.application.port.input.notification.ReleaseHeldAccountNotificationsUseCase
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationDeleteAllCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationDeleteSelectedCommand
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
) : AccountNotificationUseCase,
    ReleaseHeldAccountNotificationsUseCase {
    override fun findUnreadCount(query: MyAccountNotificationUnreadCountQuery): AccountNotificationUnreadCountResult {
        requireActiveAccount(query.accountId)
        return AccountNotificationUnreadCountResult(notifications.countUnread(query.accountId, OffsetDateTime.now(clock)))
    }

    override fun findPage(query: MyAccountNotificationPageQuery): AccountNotificationPageResult {
        requireActiveAccount(query.accountId)
        if (query.page < 0 || query.size !in 1..100) invalidInput()
        val page =
            notifications.findPage(
                AccountNotificationPageReadQuery(query.accountId, query.page, query.size, query.unreadOnly, OffsetDateTime.now(clock)),
            )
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
        // 아직 야간 보류 중인 알림은 사용자에게 없는 알림과 같게 다룬다.
        val readAt = OffsetDateTime.now(clock)
        val current = notifications.findById(command.notificationId, readAt)?.takeIf { it.accountId == command.accountId } ?: notFound()
        if (current.readAt != null) return current.toResult()
        notifications.markRead(AccountNotificationMarkReadCommand(current.id, command.accountId, readAt))
        return (notifications.findById(current.id, readAt)?.takeIf { it.accountId == command.accountId } ?: notFound()).toResult()
    }

    @Transactional
    override fun delete(command: DeleteAccountNotificationsCommand): AccountNotificationDeletionResult {
        // 활성 계정과 명시한 범위를 먼저 확인해 잘못된 선택이 전체 삭제로 해석되지 않게 한다.
        requireActiveAccount(command.accountId)
        when (command.scope) {
            AccountNotificationDeletionScope.SELECTED ->
                if (command.notificationIds.size !in 1..1000 || command.notificationIds.any { it <= 0L }) invalidInput()
            AccountNotificationDeletionScope.ALL -> if (command.notificationIds.isNotEmpty()) invalidInput()
        }
        // 한 서버 시각으로 상태를 바꾸고 같은 transaction 안에서 현재 미확인 수를 조회한다.
        val deletedAt = OffsetDateTime.now(clock)
        val count =
            when (command.scope) {
                AccountNotificationDeletionScope.SELECTED ->
                    notifications.deleteSelected(
                        AccountNotificationDeleteSelectedCommand(command.accountId, command.notificationIds.toSet(), deletedAt),
                    )
                AccountNotificationDeletionScope.ALL ->
                    notifications.deleteAll(
                        AccountNotificationDeleteAllCommand(command.accountId, deletedAt),
                    )
            }
        return AccountNotificationDeletionResult(count, notifications.countUnread(command.accountId, deletedAt))
    }

    @Transactional
    override fun releaseDue(): Int = notifications.releaseDueHeld(OffsetDateTime.now(clock))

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
