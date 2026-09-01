package kr.co.mate.mate_api.application.service.notification

import kr.co.mate.mate_api.application.port.input.notification.MarkAccountNotificationReadCommand
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationUnreadCountQuery
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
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
        `when`(notifications.countUnread(ACCOUNT_ID)).thenReturn(7L)

        val result = service.findUnreadCount(MyAccountNotificationUnreadCountQuery(ACCOUNT_ID))

        assertThat(result.unreadCount).isEqualTo(7L)
        verify(notifications).countUnread(ACCOUNT_ID)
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
        val query = AccountNotificationPageReadQuery(ACCOUNT_ID, 0, 20, true)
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
        val query = AccountNotificationPageReadQuery(ACCOUNT_ID, 0, 20, false)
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
    fun `mark read only changes the authenticated account notification and returns persisted time`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val unread = notification()
        val read = unread.copy(readAt = NOW)
        `when`(notifications.findById(NOTIFICATION_ID)).thenReturn(unread, read)
        `when`(notifications.markRead(AccountNotificationMarkReadCommand(NOTIFICATION_ID, ACCOUNT_ID, NOW))).thenReturn(true)

        val result = service.markRead(MarkAccountNotificationReadCommand(ACCOUNT_ID, NOTIFICATION_ID))

        assertThat(result.readAt).isEqualTo(NOW)
        verify(notifications).markRead(AccountNotificationMarkReadCommand(NOTIFICATION_ID, ACCOUNT_ID, NOW))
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
        titleSnapshot: String? = null,
        bodySnapshot: String? = null,
        actionPathSnapshot: String? = null,
    ) = AccountNotificationRecord(
        NOTIFICATION_ID,
        ACCOUNT_ID,
        AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_APPROVED,
        88L,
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
