package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.LoginCommand
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.input.auth.LoginUseCase
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.PasswordCredentialPort
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.util.UUID

/** DB 잠금 밖에서 로그인 제한과 BCrypt를 처리하고 성공 저장 transaction을 조율한다. */
@Service
class LoginService(
    private val accountPort: AccountPort,
    private val passwordCredentials: PasswordCredentialPort,
    private val authenticationSecrets: AuthenticationSecretPort,
    private val rateLimitTransactions: LoginRateLimitTransactionService,
    private val loginTransactions: LoginTransactionService,
    private val auditPort: AuthenticationAuditPort = AuthenticationAuditPort.NO_OP,
) : LoginUseCase {
    /** 실제 또는 dummy BCrypt를 정확히 한 번 수행하고 검증된 credential만 로그인 transaction에 전달한다. */
    override fun login(command: LoginCommand): LoginResult {
        val email = Email.of(command.email)
        requireLoginAllowed(rateLimitTransactions.checkAllowed(email, command.clientIp))

        val credential = accountPort.findAuthenticationCredentialByEmail(email)
        val passwordMatched = passwordCredentials.matchesForLogin(command.password, credential?.passwordHash)
        val authenticated = credential != null && command.password.policySatisfied && passwordMatched
        if (!authenticated) {
            throwLoginFailure(email, command.clientIp)
        }

        val sessionId = UUID.randomUUID()
        val refreshToken = authenticationSecrets.generateRefreshToken(sessionId)
        val prepared =
            PreparedLogin(
                accountId = requireNotNull(credential).accountId,
                email = email,
                passwordHashSnapshot = credential.passwordHash,
                clientIp = command.clientIp,
                sessionId = sessionId,
                refreshToken = refreshToken,
            )
        return when (val outcome = loginTransactions.login(prepared)) {
            is LoginTransactionOutcome.Succeeded -> {
                auditPort.record(AuthenticationAuditEvent.LoginSucceeded(outcome.result.accountId, outcome.result.loginSessionId))
                outcome.replacedSessionId?.let { previousSessionId ->
                    auditPort.record(
                        AuthenticationAuditEvent.WebSessionReplaced(
                            outcome.result.accountId,
                            previousSessionId,
                            outcome.result.loginSessionId,
                        ),
                    )
                }
                outcome.result
            }
            LoginTransactionOutcome.CredentialStale -> throwLoginFailure(email, command.clientIp)
            LoginTransactionOutcome.AccountNotActive ->
                throw MateException(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        }
    }

    /** 사전 제한 결과가 429라면 BCrypt를 수행하기 전에 commit된 재시도 시간을 외부 오류로 바꾼다. */
    private fun requireLoginAllowed(outcome: LoginRateLimitOutcome) {
        if (outcome is LoginRateLimitOutcome.Blocked) {
            auditPort.record(AuthenticationAuditEvent.LoginFailed(AuthenticationErrorCode.LOGIN_RATE_LIMITED.code))
            throw MateException(AuthenticationErrorCode.LOGIN_RATE_LIMITED, outcome.retryAfterSeconds)
        }
    }

    /** 실패 횟수 transaction을 먼저 commit한 뒤 일반 401 또는 제한 429를 반환한다. */
    private fun throwLoginFailure(
        email: Email,
        clientIp: String,
    ): Nothing =
        when (val outcome = rateLimitTransactions.recordFailure(email, clientIp)) {
            LoginFailureRecordOutcome.Recorded -> {
                auditPort.record(AuthenticationAuditEvent.LoginFailed(AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS.code))
                throw MateException(AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS)
            }
            is LoginFailureRecordOutcome.Blocked -> {
                auditPort.record(AuthenticationAuditEvent.LoginFailed(AuthenticationErrorCode.LOGIN_RATE_LIMITED.code))
                throw MateException(AuthenticationErrorCode.LOGIN_RATE_LIMITED, outcome.retryAfterSeconds)
            }
        }
}
