package kr.co.mate.mate_api.application.service.notificationemail

import kr.co.mate.mate_api.application.port.input.notificationemail.ChangeNotificationEmailRecipientCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.GetNotificationEmailSettingCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailSettingPort
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailSettingRecord
import kr.co.mate.mate_api.application.port.out.notificationemail.UpsertNotificationEmailSettingCommand
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.notificationemail.NotificationEmailRecipientType
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NotificationEmailErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime

class NotificationEmailSettingServiceTest {
    private val accounts = mock(AccountPort::class.java)
    private val settings = mock(NotificationEmailSettingPort::class.java)
    private val service = NotificationEmailSettingService(accounts, settings, CLOCK)

    @Test
    fun `setting이 없는 active 계정은 가입 이메일을 기본 수신처로 조회한다`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        `when`(settings.findByAccountId(ACCOUNT_ID)).thenReturn(null)

        val result = service.get(GetNotificationEmailSettingCommand(ACCOUNT_ID))

        assertThat(result.signupEmail).isEqualTo(SIGNUP_EMAIL)
        assertThat(result.alternateEmail).isNull()
        assertThat(result.recipientType).isEqualTo(NotificationEmailRecipientType.SIGNUP_EMAIL)
        assertThat(result.recipientEmail).isEqualTo(SIGNUP_EMAIL)
        verify(accounts, never()).findByIdForUpdate(ACCOUNT_ID)
    }

    @Test
    fun `PATCH는 account를 먼저 잠그고 대체 이메일을 보존한 채 가입 이메일로 전환한다`() {
        val current = setting(NotificationEmailRecipientType.ALTERNATE_EMAIL)
        val command =
            UpsertNotificationEmailSettingCommand(
                ACCOUNT_ID,
                ALTERNATE_EMAIL,
                NotificationEmailRecipientType.SIGNUP_EMAIL,
                NOW,
            )
        val saved = current.copy(recipientType = NotificationEmailRecipientType.SIGNUP_EMAIL, updatedAt = NOW)
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(settings.findByAccountId(ACCOUNT_ID)).thenReturn(current)
        `when`(settings.upsert(command)).thenReturn(saved)

        val result =
            service.change(
                ChangeNotificationEmailRecipientCommand(ACCOUNT_ID, NotificationEmailRecipientType.SIGNUP_EMAIL),
            )

        assertThat(result.recipientEmail).isEqualTo(SIGNUP_EMAIL)
        assertThat(result.alternateEmail).isEqualTo(ALTERNATE_EMAIL)
        inOrder(accounts, settings).also { order ->
            order.verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            order.verify(settings).findByAccountId(ACCOUNT_ID)
            order.verify(settings).upsert(command)
        }
    }

    @Test
    fun `인증된 대체 이메일이 없으면 alternate 선택을 저장하지 않는다`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(settings.findByAccountId(ACCOUNT_ID)).thenReturn(null)

        val error =
            assertThrows<MateException> {
                service.change(
                    ChangeNotificationEmailRecipientCommand(ACCOUNT_ID, NotificationEmailRecipientType.ALTERNATE_EMAIL),
                )
            }

        assertThat(error.errorCode).isEqualTo(NotificationEmailErrorCode.ALTERNATE_EMAIL_REQUIRED)
        verify(settings, never()).upsert(
            any(UpsertNotificationEmailSettingCommand::class.java)
                ?: UpsertNotificationEmailSettingCommand(
                    ACCOUNT_ID,
                    null,
                    NotificationEmailRecipientType.SIGNUP_EMAIL,
                    NOW,
                ),
        )
    }

    @Test
    fun `비활성 계정은 설정 조회와 변경을 거부한다`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account(AccountStatus.SUSPENDED))
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(AccountStatus.SUSPENDED))

        listOf<() -> Unit>(
            { service.get(GetNotificationEmailSettingCommand(ACCOUNT_ID)) },
            {
                service.change(
                    ChangeNotificationEmailRecipientCommand(ACCOUNT_ID, NotificationEmailRecipientType.SIGNUP_EMAIL),
                )
            },
        ).forEach { action ->
            val error = assertThrows<MateException> { action() }
            assertThat(error.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        }
        verify(settings, never()).findByAccountId(ACCOUNT_ID)
    }

    private fun account(status: AccountStatus = AccountStatus.ACTIVE) =
        AccountRecord(
            id = ACCOUNT_ID,
            email = SIGNUP_EMAIL,
            name = "사용자",
            mobilePhone = null,
            profileImageUrl = null,
            emailVerifiedAt = NOW.minusDays(1),
            twoFactorEnabled = false,
            status = status,
            createdAt = NOW.minusDays(1),
            updatedAt = NOW.minusDays(1),
            deletedAt = null,
        )

    private fun setting(recipientType: NotificationEmailRecipientType) =
        NotificationEmailSettingRecord(
            ACCOUNT_ID,
            ALTERNATE_EMAIL,
            recipientType,
            NOW.minusDays(1),
            NOW.minusDays(1),
        )

    private companion object {
        const val ACCOUNT_ID = 172L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-30T15:00:00+09:00")
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), NOW.offset)
        val SIGNUP_EMAIL: Email = Email.of("signup@example.com")
        val ALTERNATE_EMAIL: Email = Email.of("alternate@example.com")
    }
}
