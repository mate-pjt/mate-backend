package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.EmailVerificationPort
import kr.co.mate.mate_api.application.port.out.auth.SignupGrantPort
import kr.co.mate.mate_api.application.port.out.auth.command.EmailVerificationChallengeUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.EmailVerificationChallengeRecord
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.domain.auth.enums.EmailVerificationChallengeStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class EmailVerificationTransactionServiceTest {
    private val accountPort = mock(AccountPort::class.java)
    private val verificationPort = mock(EmailVerificationPort::class.java)
    private val rateLimitService = mock(AuthRateLimitService::class.java)
    private val signupGrantPort = mock(SignupGrantPort::class.java)
    private val secrets = mock(AuthenticationSecretPort::class.java)
    private val properties = mock(AuthenticationProperties::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-08-09T03:00:00Z"), ZoneOffset.UTC)
    private val service =
        EmailVerificationTransactionService(
            accountPort,
            verificationPort,
            rateLimitService,
            signupGrantPort,
            secrets,
            properties,
            clock,
        )

    @Test
    fun `send finalization locks all open requests before the active signup grant`() {
        val email = Email.of("lock-order@example.com")
        val verificationId = UUID.randomUUID()
        val requestedAt = OffsetDateTime.now(clock).minusMinutes(1)
        val current = pendingRecord(verificationId, email, requestedAt)
        val prepared = PreparedEmailVerification(verificationId, email, GeneratedVerificationCode("0123", "digest"), null)
        `when`(verificationPort.findOpenByEmailForUpdate(email)).thenReturn(listOf(current))
        `when`(accountPort.existsByEmail(email)).thenReturn(false)
        `when`(signupGrantPort.findActiveByEmailForUpdate(email)).thenReturn(null)
        `when`(properties.verificationCodeValidity).thenReturn(Duration.ofMinutes(3))
        `when`(verificationPort.update(anyUpdateCommand())).thenReturn(true)

        assertThat(service.finalizeSent(prepared)).isEqualTo(SendFinalizationOutcome.Sent)

        inOrder(verificationPort, signupGrantPort, accountPort).apply {
            verify(verificationPort).findOpenByEmailForUpdate(email)
            verify(signupGrantPort).findActiveByEmailForUpdate(email)
            verify(accountPort).existsByEmail(email)
        }
        verify(verificationPort, never()).findByIdForUpdate(verificationId)
    }

    private fun pendingRecord(
        id: UUID,
        email: Email,
        requestedAt: OffsetDateTime,
    ) = EmailVerificationChallengeRecord(
        id = id,
        email = email,
        codeDigest = "digest-$id",
        status = EmailVerificationChallengeStatus.PENDING_SEND,
        failedAttemptCount = 0,
        requestedAt = requestedAt,
        sentAt = null,
        expiresAt = null,
        completedAt = null,
        createdAt = requestedAt,
        updatedAt = requestedAt,
    )

    private fun anyUpdateCommand(): EmailVerificationChallengeUpdateCommand {
        any<EmailVerificationChallengeUpdateCommand>()
        val at = OffsetDateTime.now(clock)
        return EmailVerificationChallengeUpdateCommand(
            UUID.randomUUID(),
            "matcher-digest",
            EmailVerificationChallengeStatus.SENT,
            0,
            at,
            at.plusMinutes(3),
            null,
            at,
        )
    }
}
