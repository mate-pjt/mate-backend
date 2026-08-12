package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationConfirmCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationRequestCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationResendCommand
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.VerificationMailPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedSignupToken
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.config.properties.RateLimitProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doNothing
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Duration
import java.util.UUID

class EmailVerificationServiceTest {
    private val transactions = mock(EmailVerificationTransactionService::class.java)
    private val mailPort = mock(VerificationMailPort::class.java)
    private val audit = mock(AuthenticationAuditPort::class.java)
    private val service = EmailVerificationService(transactions, mailPort, properties(), audit)

    @Test
    fun request_blockedPreparation_mapsRetryAfterWithoutSendingMail() {
        `when`(transactions.prepareRequest(EMAIL, CLIENT_IP)).thenReturn(SendPreparationOutcome.RateLimited(42))

        assertError(AuthenticationErrorCode.EMAIL_VERIFICATION_RATE_LIMITED, 42) {
            service.request(EmailVerificationRequestCommand(EMAIL, CLIENT_IP))
        }
        verify(mailPort, never()).sendVerificationCode(EMAIL, CODE)
        verify(audit).record(
            AuthenticationAuditEvent.EmailRateLimited(AuthenticationErrorCode.EMAIL_VERIFICATION_RATE_LIMITED.code),
        )
    }

    @Test
    fun resend_missingVerification_mapsInvalidWithoutSendingMail() {
        `when`(transactions.prepareResend(VERIFICATION_ID, CLIENT_IP)).thenReturn(SendPreparationOutcome.Invalid)

        assertError(AuthenticationErrorCode.VERIFICATION_INVALID) {
            service.resend(EmailVerificationResendCommand(VERIFICATION_ID, CLIENT_IP))
        }
        verify(mailPort, never()).sendVerificationCode(EMAIL, CODE)
    }

    @Test
    fun request_successfulMailWithRegisteredFinalization_mapsEmailConflict() {
        val prepared = prepared()
        `when`(transactions.prepareRequest(EMAIL, CLIENT_IP)).thenReturn(SendPreparationOutcome.Prepared(prepared))
        doNothing().`when`(mailPort).sendVerificationCode(EMAIL, CODE)
        `when`(transactions.finalizeSent(prepared)).thenReturn(SendFinalizationOutcome.EmailRegistered)

        assertError(AuthenticationErrorCode.EMAIL_ALREADY_REGISTERED) {
            service.request(EmailVerificationRequestCommand(EMAIL, CLIENT_IP))
        }
    }

    @Test
    fun request_mailFailureWithFailedFinalization_doesNotExposeCauseAndMapsDeliveryFailure() {
        val prepared = prepared()
        val smtpFailure = IllegalStateException("smtp unavailable")
        `when`(transactions.prepareRequest(EMAIL, CLIENT_IP)).thenReturn(SendPreparationOutcome.Prepared(prepared))
        doThrow(smtpFailure).`when`(mailPort).sendVerificationCode(EMAIL, CODE)
        `when`(transactions.finalizeFailed(prepared)).thenReturn(SendFinalizationOutcome.SendFailed)

        assertThatThrownBy { service.request(EmailVerificationRequestCommand(EMAIL, CLIENT_IP)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.EMAIL_DELIVERY_FAILED)
                assertThat(it.cause).isNull()
            }
        verify(audit).record(AuthenticationAuditEvent.EmailSendFailed(VERIFICATION_ID))
    }

    @Test
    fun confirm_terminalOutcomes_mapApprovedErrorsAndRetryAfter() {
        val cases =
            listOf(
                ConfirmationOutcome.RateLimited(37) to ExpectedError(AuthenticationErrorCode.EMAIL_VERIFICATION_RATE_LIMITED, 37),
                ConfirmationOutcome.Invalid to ExpectedError(AuthenticationErrorCode.VERIFICATION_INVALID),
                ConfirmationOutcome.Expired to ExpectedError(AuthenticationErrorCode.VERIFICATION_EXPIRED),
                ConfirmationOutcome.Locked to ExpectedError(AuthenticationErrorCode.VERIFICATION_LOCKED, 60),
                ConfirmationOutcome.AlreadyCompleted to ExpectedError(AuthenticationErrorCode.VERIFICATION_ALREADY_COMPLETED),
                ConfirmationOutcome.EmailRegistered to ExpectedError(AuthenticationErrorCode.EMAIL_ALREADY_REGISTERED),
            )

        cases.forEach { (outcome, expected) ->
            `when`(transactions.confirm(VERIFICATION_ID, "0123", CLIENT_IP)).thenReturn(outcome)

            assertError(expected.errorCode, expected.retryAfterSeconds) {
                service.confirm(EmailVerificationConfirmCommand(VERIFICATION_ID, "0123", CLIENT_IP))
            }
        }
        verify(audit).record(AuthenticationAuditEvent.EmailLocked(VERIFICATION_ID))
    }

    @Test
    fun confirm_confirmedOutcome_returnsRedactedSignupTokenResult() {
        val token = GeneratedSignupToken("signup-token", "signup-digest")
        `when`(transactions.confirm(VERIFICATION_ID, "0123", CLIENT_IP)).thenReturn(ConfirmationOutcome.Confirmed(token))

        val result = service.confirm(EmailVerificationConfirmCommand(VERIFICATION_ID, "0123", CLIENT_IP))

        assertThat(result.signupToken).isEqualTo("signup-token")
        assertThat(result.expiresInSeconds).isEqualTo(600)
        assertThat(result.toString()).doesNotContain("signup-token", "signup-digest")
    }

    private fun prepared() = PreparedEmailVerification(VERIFICATION_ID, EMAIL, CODE, null)

    private fun assertError(
        errorCode: AuthenticationErrorCode,
        retryAfterSeconds: Long? = null,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(errorCode)
                assertThat(it.retryAfterSeconds).isEqualTo(retryAfterSeconds)
            }
    }

    private data class ExpectedError(
        val errorCode: AuthenticationErrorCode,
        val retryAfterSeconds: Long? = null,
    )

    private fun properties() =
        AuthenticationProperties(
            verificationCodeValidity = Duration.ofMinutes(3),
            signupGrantValidity = Duration.ofMinutes(10),
            resendAfter = Duration.ofSeconds(60),
            verificationHmacKey = KEY_A,
            rateLimitHmacKey = KEY_B,
            mailFrom = "test@mate.local",
            rateLimits = RateLimitProperties(5, 10, 30, 100, 50, Duration.ofMinutes(10), 5, 50, Duration.ofMinutes(15)),
        )

    private companion object {
        private val VERIFICATION_ID = UUID.fromString("00000000-0000-0000-0000-000000000001")
        private val EMAIL = Email.of("user@example.com")
        private val CODE = GeneratedVerificationCode("0123", "code-digest")
        const val CLIENT_IP = "127.0.0.1"
        const val KEY_A = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        const val KEY_B = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8="
    }
}
