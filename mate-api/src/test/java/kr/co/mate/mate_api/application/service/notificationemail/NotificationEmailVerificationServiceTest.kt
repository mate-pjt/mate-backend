package kr.co.mate.mate_api.application.service.notificationemail

import kr.co.mate.mate_api.application.port.input.notificationemail.ConfirmNotificationEmailVerificationCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.StartNotificationEmailVerificationCommand
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationMailPort
import kr.co.mate.mate_api.application.port.out.notificationemail.SendNotificationEmailVerificationMailCommand
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NotificationEmailErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class NotificationEmailVerificationServiceTest {
    private val transactions = mock(NotificationEmailVerificationTransactionService::class.java)
    private val mail = mock(NotificationEmailVerificationMailPort::class.java)
    private val service = NotificationEmailVerificationService(transactions, mail)

    @Test
    fun `start는 DB 준비가 끝난 뒤 원문 코드를 메일로 보내고 공개 시각만 반환한다`() {
        val prepared = prepared()
        val command = StartNotificationEmailVerificationCommand(ACCOUNT_ID, TARGET_EMAIL)
        `when`(transactions.prepareStart(ACCOUNT_ID, TARGET_EMAIL)).thenReturn(prepared)

        val result = service.start(command)

        val captor = ArgumentCaptor.forClass(SendNotificationEmailVerificationMailCommand::class.java)
        verify(mail).send(captor.capture() ?: SendNotificationEmailVerificationMailCommand(TARGET_EMAIL, CODE))
        assertThat(captor.value.recipient).isEqualTo(TARGET_EMAIL)
        assertThat(captor.value.code).isEqualTo(CODE)
        assertThat(result.verificationId).isEqualTo(VERIFICATION_ID)
        assertThat(result.expiresAt).isEqualTo(EXPIRES_AT)
        assertThat(command.toString()).contains("accountId=$ACCOUNT_ID").doesNotContain(TARGET_EMAIL.value)
        assertThat(prepared.toString())
            .contains("verificationId=$VERIFICATION_ID", "accountId=$ACCOUNT_ID")
            .doesNotContain(TARGET_EMAIL.value, CODE)
    }

    @Test
    fun `메일과 cleanup 실패 원문은 제거하고 안전한 내부 오류만 반환한다`() {
        val prepared = prepared()
        val mailFailure = IllegalStateException("recipient=alternate@example.com payload=0172")
        val cleanupFailure = IllegalStateException("cleanup recipient=alternate@example.com")
        `when`(transactions.prepareStart(ACCOUNT_ID, TARGET_EMAIL)).thenReturn(prepared)
        doThrow(mailFailure)
            .`when`(mail)
            .send(
                any(SendNotificationEmailVerificationMailCommand::class.java)
                    ?: SendNotificationEmailVerificationMailCommand(TARGET_EMAIL, CODE),
            )
        doThrow(cleanupFailure).`when`(transactions).discardUndelivered(ACCOUNT_ID, VERIFICATION_ID)

        val thrown =
            assertThrows<MateException> {
                service.start(StartNotificationEmailVerificationCommand(ACCOUNT_ID, TARGET_EMAIL))
            }

        assertThat(thrown.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(thrown.message).doesNotContain("alternate@example.com", "0172", "smtp", "cleanup")
        assertThat(thrown.cause).isNull()
        assertThat(thrown.suppressed).isEmpty()
        verify(transactions).discardUndelivered(ACCOUNT_ID, VERIFICATION_ID)
    }

    @Test
    fun `confirm의 상태 결과는 transaction commit 뒤 안정적인 공개 오류로 바꾼다`() {
        val outcomes =
            listOf(
                NotificationEmailConfirmationOutcome.Invalid to NotificationEmailErrorCode.VERIFICATION_INVALID,
                NotificationEmailConfirmationOutcome.Expired to NotificationEmailErrorCode.VERIFICATION_EXPIRED,
                NotificationEmailConfirmationOutcome.AttemptsExceeded to NotificationEmailErrorCode.VERIFICATION_ATTEMPTS_EXCEEDED,
            )

        outcomes.forEach { (outcome, errorCode) ->
            `when`(transactions.confirm(ACCOUNT_ID, VERIFICATION_ID, CODE)).thenReturn(outcome)

            val error =
                assertThrows<MateException> {
                    service.confirm(ConfirmNotificationEmailVerificationCommand(ACCOUNT_ID, VERIFICATION_ID, CODE))
                }

            assertThat(error.errorCode).isEqualTo(errorCode)
        }
    }

    private fun prepared() =
        PreparedNotificationEmailVerification(
            VERIFICATION_ID,
            ACCOUNT_ID,
            TARGET_EMAIL,
            CODE,
            EXPIRES_AT,
            RESEND_AVAILABLE_AT,
        )

    private companion object {
        const val ACCOUNT_ID = 172L
        const val CODE = "9384"
        val VERIFICATION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000172")
        val TARGET_EMAIL: Email = Email.of("alternate@example.com")
        val EXPIRES_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-30T15:03:00+09:00")
        val RESEND_AVAILABLE_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-30T15:01:00+09:00")
    }
}
