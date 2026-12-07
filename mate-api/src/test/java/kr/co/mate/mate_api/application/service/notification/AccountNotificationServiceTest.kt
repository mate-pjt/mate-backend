package kr.co.mate.mate_api.application.service.notification

import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationDeletionScope
import kr.co.mate.mate_api.application.port.input.notification.DeleteAccountNotificationsCommand
import kr.co.mate.mate_api.application.port.input.notification.MarkAccountNotificationReadCommand
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationUnreadCountQuery
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationDeleteAllCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationDeleteSelectedCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationMarkReadCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadModel
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadQuery
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class AccountNotificationServiceTest {
    private val accounts = mock(AccountPort::class.java)
    private val notifications = mock(AccountNotificationPort::class.java)
    private val service = AccountNotificationService(accounts, notifications, CLOCK)

    @Test
    fun `unread count validates active account and returns the exact persistence result`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        `when`(notifications.countUnread(ACCOUNT_ID, NOW)).thenReturn(7L)

        val result = service.findUnreadCount(MyAccountNotificationUnreadCountQuery(ACCOUNT_ID))

        assertThat(result.unreadCount).isEqualTo(7L)
        verify(notifications).countUnread(ACCOUNT_ID, NOW)
    }

    @Test
    fun `unread count rejects inactive account before persistence delegation`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account().copy(status = AccountStatus.SUSPENDED))

        assertThatThrownBy { service.findUnreadCount(MyAccountNotificationUnreadCountQuery(ACCOUNT_ID)) }
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
            }
        verifyNoInteractions(notifications)
    }

    @Test
    fun `unread count rejects a missing account before persistence delegation`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(null)

        assertThatThrownBy { service.findUnreadCount(MyAccountNotificationUnreadCountQuery(ACCOUNT_ID)) }
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_FOUND)
            }
        verifyNoInteractions(notifications)
    }

    @Test
    fun `unread count rejects a deleted active account before persistence delegation`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account().copy(deletedAt = NOW))

        assertThatThrownBy { service.findUnreadCount(MyAccountNotificationUnreadCountQuery(ACCOUNT_ID)) }
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
            }
        verifyNoInteractions(notifications)
    }

    @Test
    fun `page returns unread count independently from the selected filter page`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val query = AccountNotificationPageReadQuery(ACCOUNT_ID, 0, 20, true, NOW)
        `when`(notifications.findPage(query)).thenReturn(AccountNotificationPageReadModel(listOf(notification()), 1L, 4L))

        val result = service.findPage(MyAccountNotificationPageQuery(ACCOUNT_ID, 0, 20, true))

        assertThat(result.content).hasSize(1)
        assertThat(result.content.single().titleSnapshot).isNull()
        assertThat(result.content.single().bodySnapshot).isNull()
        assertThat(result.content.single().actionPathSnapshot).isNull()
        assertThat(result.totalElements).isEqualTo(1L)
        assertThat(result.unreadCount).isEqualTo(4L)
    }

    @Test
    fun `page preserves non-null delivery snapshots in the service result`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val query = AccountNotificationPageReadQuery(ACCOUNT_ID, 0, 20, false, NOW)
        `when`(notifications.findPage(query)).thenReturn(
            AccountNotificationPageReadModel(
                listOf(
                    notification(
                        titleSnapshot = "소속 신청 승인",
                        bodySnapshot = "요청한 소속 신청이 승인되었습니다.",
                        actionPathSnapshot = "/companies/88/memberships",
                    ),
                ),
                1L,
                0L,
            ),
        )

        val result = service.findPage(MyAccountNotificationPageQuery(ACCOUNT_ID, 0, 20, false))

        val item = result.content.single()
        assertThat(item.titleSnapshot).isEqualTo("소속 신청 승인")
        assertThat(item.bodySnapshot).isEqualTo("요청한 소속 신청이 승인되었습니다.")
        assertThat(item.actionPathSnapshot).isEqualTo("/companies/88/memberships")
    }

    @Test
    fun `page preserves every bid notice notification type and stored display value`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val query = AccountNotificationPageReadQuery(ACCOUNT_ID, 0, 20, false, NOW)
        val types =
            listOf(
                AccountNotificationType.BID_NOTICE_CORRECTED,
                AccountNotificationType.BID_NOTICE_REANNOUNCED,
                AccountNotificationType.BID_NOTICE_RESULT_COMPLETED,
            )
        `when`(notifications.findPage(query)).thenReturn(
            AccountNotificationPageReadModel(
                types.mapIndexed { index, type ->
                    notification(
                        type = type,
                        resourceId = 300L + index,
                        titleSnapshot = "${type.name} 제목",
                        bodySnapshot = "${type.name} 본문",
                        actionPathSnapshot = "/bid-notices/${300L + index}",
                    )
                },
                types.size.toLong(),
                types.size.toLong(),
            ),
        )

        val result = service.findPage(MyAccountNotificationPageQuery(ACCOUNT_ID, 0, 20, false))

        assertThat(result.content.map { it.type }).containsExactlyElementsOf(types)
        assertThat(result.content.map { it.resourceId }).containsExactly(300L, 301L, 302L)
        assertThat(result.content.map { it.titleSnapshot }).containsExactlyElementsOf(types.map { "${it.name} 제목" })
        assertThat(result.content.map { it.bodySnapshot }).containsExactlyElementsOf(types.map { "${it.name} 본문" })
        assertThat(result.content.map { it.actionPathSnapshot })
            .containsExactly("/bid-notices/300", "/bid-notices/301", "/bid-notices/302")
    }

    @Test
    fun `mark read only changes the authenticated account notification and returns persisted time`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val unread = notification()
        val read = unread.copy(readAt = NOW)
        `when`(notifications.findById(NOTIFICATION_ID, NOW)).thenReturn(unread, read)
        `when`(notifications.markRead(AccountNotificationMarkReadCommand(NOTIFICATION_ID, ACCOUNT_ID, NOW))).thenReturn(true)

        val result = service.markRead(MarkAccountNotificationReadCommand(ACCOUNT_ID, NOTIFICATION_ID))

        assertThat(result.readAt).isEqualTo(NOW)
        verify(notifications).markRead(AccountNotificationMarkReadCommand(NOTIFICATION_ID, ACCOUNT_ID, NOW))
    }

    @Test
    fun `mark read preserves a bid notice notification type and display values`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val unread =
            notification(
                type = AccountNotificationType.BID_NOTICE_RESULT_COMPLETED,
                resourceId = 901L,
                titleSnapshot = "개찰 결과가 공개되었습니다",
                bodySnapshot = "도로 보수 공사",
                actionPathSnapshot = "/bid-notices/901",
            )
        val read = unread.copy(readAt = NOW)
        `when`(notifications.findById(NOTIFICATION_ID, NOW)).thenReturn(unread, read)
        `when`(notifications.markRead(AccountNotificationMarkReadCommand(NOTIFICATION_ID, ACCOUNT_ID, NOW))).thenReturn(true)

        val result = service.markRead(MarkAccountNotificationReadCommand(ACCOUNT_ID, NOTIFICATION_ID))

        assertThat(result.type).isEqualTo(AccountNotificationType.BID_NOTICE_RESULT_COMPLETED)
        assertThat(result.resourceId).isEqualTo(901L)
        assertThat(result.titleSnapshot).isEqualTo("개찰 결과가 공개되었습니다")
        assertThat(result.bodySnapshot).isEqualTo("도로 보수 공사")
        assertThat(result.actionPathSnapshot).isEqualTo("/bid-notices/901")
        assertThat(result.readAt).isEqualTo(NOW)
    }

    @Test
    fun `selected delete normalizes ids uses server clock and returns actual counts`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val stored = AccountNotificationDeleteSelectedCommand(ACCOUNT_ID, setOf(11L, 12L), NOW)
        `when`(notifications.deleteSelected(stored)).thenReturn(2L)
        `when`(notifications.countUnread(ACCOUNT_ID, NOW)).thenReturn(7L)
        val result =
            service.delete(
                DeleteAccountNotificationsCommand(ACCOUNT_ID, AccountNotificationDeletionScope.SELECTED, listOf(11L, 11L, 12L)),
            )
        assertThat(result.deletedCount).isEqualTo(2L)
        assertThat(result.unreadCount).isEqualTo(7L)
        verify(notifications).deleteSelected(stored)
    }

    @Test
    fun `all delete does not derive scope from loaded ids`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val stored = AccountNotificationDeleteAllCommand(ACCOUNT_ID, NOW)
        `when`(notifications.deleteAll(stored)).thenReturn(45L)
        val result = service.delete(DeleteAccountNotificationsCommand(ACCOUNT_ID, AccountNotificationDeletionScope.ALL))
        assertThat(result.deletedCount).isEqualTo(45L)
        assertThat(result.unreadCount).isZero()
        verify(notifications).deleteAll(stored)
    }

    @Test
    fun `invalid delete combinations never reach persistence including oversized duplicate input`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val commands =
            listOf(
                DeleteAccountNotificationsCommand(ACCOUNT_ID, AccountNotificationDeletionScope.SELECTED),
                DeleteAccountNotificationsCommand(ACCOUNT_ID, AccountNotificationDeletionScope.SELECTED, listOf(0L)),
                DeleteAccountNotificationsCommand(ACCOUNT_ID, AccountNotificationDeletionScope.SELECTED, listOf(-1L)),
                DeleteAccountNotificationsCommand(ACCOUNT_ID, AccountNotificationDeletionScope.SELECTED, List(1001) { 1L }),
                DeleteAccountNotificationsCommand(ACCOUNT_ID, AccountNotificationDeletionScope.ALL, listOf(1L)),
            )
        commands.forEach { command -> assertThatThrownBy { service.delete(command) }.isInstanceOf(MateException::class.java) }
        verifyNoInteractions(notifications)
    }

    @Test
    fun `inactive account cannot delete notifications`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account().copy(status = AccountStatus.SUSPENDED))
        assertThatThrownBy { service.delete(DeleteAccountNotificationsCommand(ACCOUNT_ID, AccountNotificationDeletionScope.ALL)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE) }
        verifyNoInteractions(notifications)
    }

    @Test
    fun `보류 알림 공개는 서버 Clock의 현재 시각을 기준으로 공개한 건수를 돌려준다`() {
        `when`(notifications.releaseDueHeld(NOW)).thenReturn(3)

        assertThat(service.releaseDue()).isEqualTo(3)
        verify(notifications).releaseDueHeld(NOW)
    }

    private fun account() =
        AccountRecord(
            ACCOUNT_ID,
            Email.of("contact@example.com"),
            "사용자",
            null,
            null,
            null,
            false,
            AccountStatus.ACTIVE,
            NOW.minusDays(1),
            NOW.minusDays(1),
            null,
        )

    private fun notification(
        type: AccountNotificationType = AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_APPROVED,
        resourceId: Long = 88L,
        titleSnapshot: String? = null,
        bodySnapshot: String? = null,
        actionPathSnapshot: String? = null,
    ) = AccountNotificationRecord(
        NOTIFICATION_ID,
        ACCOUNT_ID,
        type,
        resourceId,
        "COMPANY_MEMBERSHIP_REQUEST_APPROVED:88",
        titleSnapshot,
        bodySnapshot,
        actionPathSnapshot,
        NOW.minusMinutes(1),
        null,
    )

    private companion object {
        const val ACCOUNT_ID = 10L
        const val NOTIFICATION_ID = 20L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)
    }
}
