package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.LoginCommand
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountAuthenticationCredentialRecord
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.PasswordCredentialPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.vo.LoginPassword
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class LoginServiceTest {
    private val accountPort = mock(AccountPort::class.java)
    private val passwordPort = mock(PasswordCredentialPort::class.java)
    private val secretPort = mock(AuthenticationSecretPort::class.java)
    private val rateTransactions = mock(LoginRateLimitTransactionService::class.java)
    private val loginTransactions = mock(LoginTransactionService::class.java)
    private val audit = mock(AuthenticationAuditPort::class.java)
    private val service = LoginService(accountPort, passwordPort, secretPort, rateTransactions, loginTransactions, audit)

    @Test
    fun `valid credential performs real bcrypt outside transaction and returns successful login`() {
        val command = command("Password1!")
        val credential = credential()
        val expected = result()
        val previousSessionId = UUID.randomUUID()
        allowLogin()
        `when`(accountPort.findAuthenticationCredentialByEmail(EMAIL)).thenReturn(credential)
        `when`(passwordPort.matchesForLogin(command.password, credential.passwordHash)).thenReturn(true)
        `when`(secretPort.generateRefreshToken(anyUuid())).thenAnswer { generatedRefresh(it.getArgument(0)) }
        `when`(loginTransactions.login(anyPreparedLogin()))
            .thenReturn(LoginTransactionOutcome.Succeeded(expected, previousSessionId))

        assertThat(service.login(command)).isSameAs(expected)

        verify(passwordPort).matchesForLogin(command.password, credential.passwordHash)
        verify(audit).record(AuthenticationAuditEvent.LoginSucceeded(expected.accountId, expected.loginSessionId))
        verify(audit).record(
            AuthenticationAuditEvent.WebSessionReplaced(expected.accountId, previousSessionId, expected.loginSessionId),
        )
        verifyNoInteractionsAfterSuccess()
        assertThat(command.toString()).doesNotContain(command.password.value, command.clientIp)
    }

    @Test
    fun `policy violation performs dummy bcrypt once and fails even when comparison returns true`() {
        val command = command("한".repeat(100))
        val credential = credential()
        allowLogin()
        `when`(accountPort.findAuthenticationCredentialByEmail(EMAIL)).thenReturn(credential)
        `when`(passwordPort.matchesForLogin(command.password, credential.passwordHash)).thenReturn(true)
        `when`(rateTransactions.recordFailure(EMAIL, CLIENT_IP)).thenReturn(LoginFailureRecordOutcome.Recorded)

        assertInvalidCredentials { service.login(command) }

        verify(passwordPort).matchesForLogin(command.password, credential.passwordHash)
        verify(rateTransactions).recordFailure(EMAIL, CLIENT_IP)
        verify(audit).record(AuthenticationAuditEvent.LoginFailed(AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS.code))
        verifyNoInteractions(secretPort, loginTransactions)
    }

    @Test
    fun `missing account fails after dummy comparison even when dummy result is true`() {
        val command = command("Password1!")
        allowLogin()
        `when`(accountPort.findAuthenticationCredentialByEmail(EMAIL)).thenReturn(null)
        `when`(passwordPort.matchesForLogin(command.password, null)).thenReturn(true)
        `when`(rateTransactions.recordFailure(EMAIL, CLIENT_IP)).thenReturn(LoginFailureRecordOutcome.Recorded)

        assertInvalidCredentials { service.login(command) }

        verify(passwordPort).matchesForLogin(command.password, null)
        verifyNoInteractions(secretPort, loginTransactions)
    }

    @Test
    fun `password hash change outcome records failure before returning invalid credentials`() {
        val command = command("Password1!")
        prepareMatchedCredential(command)
        `when`(loginTransactions.login(anyPreparedLogin())).thenReturn(LoginTransactionOutcome.CredentialStale)
        `when`(rateTransactions.recordFailure(EMAIL, CLIENT_IP)).thenReturn(LoginFailureRecordOutcome.Recorded)

        assertInvalidCredentials { service.login(command) }

        verify(rateTransactions).recordFailure(EMAIL, CLIENT_IP)
    }

    @Test
    fun `matching password for inactive account returns 403 without changing failure counters`() {
        val command = command("Password1!")
        prepareMatchedCredential(command)
        `when`(loginTransactions.login(anyPreparedLogin())).thenReturn(LoginTransactionOutcome.AccountNotActive)

        assertThatThrownBy { service.login(command) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
            }
        verify(rateTransactions, never()).recordFailure(EMAIL, CLIENT_IP)
    }

    @Test
    fun `preexisting login limit returns 429 before credential lookup or bcrypt`() {
        `when`(rateTransactions.checkAllowed(EMAIL, CLIENT_IP)).thenReturn(LoginRateLimitOutcome.Blocked(42))

        assertThatThrownBy { service.login(command("Password1!")) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.LOGIN_RATE_LIMITED)
                assertThat(it.retryAfterSeconds).isEqualTo(42)
            }
        verifyNoInteractions(accountPort, passwordPort, secretPort, loginTransactions)
        verify(audit).record(AuthenticationAuditEvent.LoginFailed(AuthenticationErrorCode.LOGIN_RATE_LIMITED.code))
    }

    @Test
    fun `failure recheck limit returns 429 without entering login transaction`() {
        val command = command("Wrong123!")
        allowLogin()
        `when`(accountPort.findAuthenticationCredentialByEmail(EMAIL)).thenReturn(credential())
        `when`(passwordPort.matchesForLogin(command.password, "bcrypt-hash")).thenReturn(false)
        `when`(rateTransactions.recordFailure(EMAIL, CLIENT_IP)).thenReturn(LoginFailureRecordOutcome.Blocked(60))

        assertThatThrownBy { service.login(command) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.LOGIN_RATE_LIMITED)
                assertThat(it.retryAfterSeconds).isEqualTo(60)
            }
        verifyNoInteractions(secretPort, loginTransactions)
    }

    private fun prepareMatchedCredential(command: LoginCommand) {
        allowLogin()
        `when`(accountPort.findAuthenticationCredentialByEmail(EMAIL)).thenReturn(credential())
        `when`(passwordPort.matchesForLogin(command.password, "bcrypt-hash")).thenReturn(true)
        `when`(secretPort.generateRefreshToken(anyUuid())).thenAnswer { generatedRefresh(it.getArgument(0)) }
    }

    private fun allowLogin() {
        `when`(rateTransactions.checkAllowed(EMAIL, CLIENT_IP)).thenReturn(LoginRateLimitOutcome.Allowed)
    }

    private fun assertInvalidCredentials(block: () -> Unit) {
        assertThatThrownBy(block)
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS)
            }
    }

    private fun command(password: String) = LoginCommand(EMAIL.value, LoginPassword.of(password), CLIENT_IP)

    private fun credential() = AccountAuthenticationCredentialRecord(123L, "bcrypt-hash", AccountStatus.ACTIVE)

    private fun generatedRefresh(sessionId: UUID) = GeneratedRefreshToken(sessionId, "$sessionId.${"R".repeat(43)}", "refresh-digest")

    private fun result(): LoginResult {
        val sessionId = UUID.randomUUID()
        return LoginResult(
            accountId = 123L,
            email = EMAIL,
            loginSessionId = sessionId,
            accessToken = AuthenticationAccessToken("access.jwt", NOW.plusMinutes(30)),
            refreshToken = BrowserRefreshToken(sessionId, "$sessionId.${"R".repeat(43)}"),
            refreshExpiresAt = NOW.plusDays(7),
            companyMembership = null,
        )
    }

    private fun verifyNoInteractionsAfterSuccess() {
        verify(rateTransactions, never()).recordFailure(EMAIL, CLIENT_IP)
    }

    private fun anyUuid(): UUID {
        any<UUID>()
        return UUID.randomUUID()
    }

    private fun anyPreparedLogin(): PreparedLogin {
        any<PreparedLogin>()
        val sessionId = UUID.randomUUID()
        return PreparedLogin(123L, EMAIL, "hash", CLIENT_IP, sessionId, generatedRefresh(sessionId))
    }

    private companion object {
        val EMAIL: Email = Email.of("login@example.com")
        const val CLIENT_IP = "127.0.0.1"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-10T12:00:00Z")
    }
}
