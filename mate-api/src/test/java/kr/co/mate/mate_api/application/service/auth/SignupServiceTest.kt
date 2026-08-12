package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.SignupCommand
import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.PasswordCredentialPort
import kr.co.mate.mate_api.application.port.out.auth.SignupGrantPort
import kr.co.mate.mate_api.application.port.out.auth.result.AccountPasswordHash
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.SignupGrantRecord
import kr.co.mate.mate_api.domain.auth.enums.SignupGrantStatus
import kr.co.mate.mate_api.domain.auth.vo.AccountPassword
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class SignupServiceTest {
    private val grantPort = mock(SignupGrantPort::class.java)
    private val passwordPort = mock(PasswordCredentialPort::class.java)
    private val secretPort = mock(AuthenticationSecretPort::class.java)
    private val transactions = mock(SignupTransactionService::class.java)
    private val audit = mock(AuthenticationAuditPort::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-08-10T03:00:00Z"), ZoneOffset.UTC)
    private val service = SignupService(grantPort, passwordPort, secretPort, transactions, clock, audit)

    @Test
    fun `signup performs preliminary lookup and bcrypt before entering the locking transaction`() {
        val command = SignupCommand("A".repeat(43), "Password1!")
        val sessionId = UUID.randomUUID()
        val refresh = GeneratedRefreshToken(sessionId, "$sessionId.${"B".repeat(43)}", "refresh-digest")
        val expected = mock(SignupResult::class.java)
        `when`(expected.accountId).thenReturn(1L)
        `when`(expected.loginSessionId).thenReturn(sessionId)
        `when`(secretPort.digestSignupToken(command.signupToken)).thenReturn("signup-digest")
        `when`(grantPort.findByTokenDigest("signup-digest")).thenReturn(activeGrant())
        `when`(passwordPort.hash(anyPassword())).thenReturn(AccountPasswordHash("bcrypt-hash"))
        `when`(secretPort.generateRefreshToken(anyUuid())).thenReturn(refresh)
        `when`(transactions.signup(anyPrepared())).thenReturn(expected)

        assertThat(service.signup(command)).isSameAs(expected)

        inOrder(secretPort, grantPort, passwordPort, transactions).apply {
            verify(secretPort).digestSignupToken(command.signupToken)
            verify(grantPort).findByTokenDigest("signup-digest")
            verify(passwordPort).hash(anyPassword())
            verify(secretPort).generateRefreshToken(anyUuid())
            verify(transactions).signup(anyPrepared())
        }
        verify(grantPort, never()).findByTokenDigestForUpdate("signup-digest")
        verify(audit).record(AuthenticationAuditEvent.SignupCompleted(1L, sessionId))
        assertThat(command.toString()).doesNotContain(command.signupToken, command.password)
    }

    @Test
    fun `expired preliminary grant is rejected before password hashing`() {
        val command = SignupCommand("A".repeat(43), "Password1!")
        `when`(secretPort.digestSignupToken(command.signupToken)).thenReturn("signup-digest")
        `when`(grantPort.findByTokenDigest("signup-digest"))
            .thenReturn(activeGrant(expiresAt = OffsetDateTime.now(clock)))

        assertThatThrownBy { service.signup(command) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.SIGNUP_GRANT_EXPIRED)
            }
        verify(passwordPort, never()).hash(anyPassword())
        verify(transactions, never()).signup(anyPrepared())
    }

    @Test
    fun `malformed signup token is rejected before grant lookup password hashing and transaction`() {
        val command = SignupCommand("", "Password1!")
        `when`(secretPort.digestSignupToken(command.signupToken))
            .thenThrow(MateException(AuthenticationErrorCode.SIGNUP_GRANT_INVALID))

        assertThatThrownBy { service.signup(command) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.SIGNUP_GRANT_INVALID)
            }
        verify(secretPort).digestSignupToken(command.signupToken)
        verifyNoInteractions(grantPort, passwordPort, transactions)
    }

    @Test
    fun signup_missingPreliminaryGrant_rejectsBeforeCredentialWork() {
        assertUnusableGrant(null)
    }

    @Test
    fun signup_consumedPreliminaryGrant_rejectsBeforeCredentialWork() {
        assertUnusableGrant(
            activeGrant().copy(
                tokenDigest = null,
                consumedAt = OffsetDateTime.now(clock).minusSeconds(1),
                status = SignupGrantStatus.CONSUMED,
            ),
        )
    }

    @Test
    fun signup_invalidatedPreliminaryGrant_rejectsBeforeCredentialWork() {
        assertUnusableGrant(
            activeGrant().copy(
                tokenDigest = null,
                invalidatedAt = OffsetDateTime.now(clock).minusSeconds(1),
                status = SignupGrantStatus.INVALIDATED,
            ),
        )
    }

    @Test
    fun signup_futureIssuedPreliminaryGrant_rejectsBeforeCredentialWork() {
        assertUnusableGrant(activeGrant().copy(issuedAt = OffsetDateTime.now(clock).plusSeconds(1)))
    }

    private fun assertUnusableGrant(grant: SignupGrantRecord?) {
        val command = SignupCommand("A".repeat(43), "Password1!")
        `when`(secretPort.digestSignupToken(command.signupToken)).thenReturn("signup-digest")
        `when`(grantPort.findByTokenDigest("signup-digest")).thenReturn(grant)

        assertThatThrownBy { service.signup(command) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.SIGNUP_GRANT_INVALID)
            }
        verify(passwordPort, never()).hash(anyPassword())
        verify(secretPort, never()).generateRefreshToken(anyUuid())
        verify(transactions, never()).signup(anyPrepared())
    }

    private fun activeGrant(expiresAt: OffsetDateTime = OffsetDateTime.now(clock).plusMinutes(10)) =
        SignupGrantRecord(
            id = UUID.randomUUID(),
            verificationChallengeId = UUID.randomUUID(),
            email = Email.of("signup@example.com"),
            tokenDigest = "signup-digest",
            issuedAt = OffsetDateTime.now(clock).minusMinutes(1),
            expiresAt = expiresAt,
            consumedAt = null,
            invalidatedAt = null,
            status = SignupGrantStatus.ACTIVE,
            createdAt = OffsetDateTime.now(clock).minusMinutes(1),
            updatedAt = OffsetDateTime.now(clock).minusMinutes(1),
        )

    private fun anyPassword(): AccountPassword {
        any<AccountPassword>()
        return AccountPassword.of("Matcher1!")
    }

    private fun anyPrepared(): PreparedSignup {
        any<PreparedSignup>()
        val sessionId = UUID.randomUUID()
        return PreparedSignup(
            "matcher-digest",
            AccountPasswordHash("matcher-hash"),
            sessionId,
            GeneratedRefreshToken(sessionId, "$sessionId.${"C".repeat(43)}", "matcher-refresh-digest"),
        )
    }

    private fun anyUuid(): UUID {
        any<UUID>()
        return UUID.randomUUID()
    }
}
