package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.SignupCommand
import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.application.port.input.auth.SignupUseCase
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
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** DB 잠금 전에 가입 권한을 예비 검증하고 느린 BCrypt와 refresh credential 생성을 완료한다. */
@Service
class SignupService(
    private val signupGrantPort: SignupGrantPort,
    private val passwordCredentialPort: PasswordCredentialPort,
    private val authenticationSecretPort: AuthenticationSecretPort,
    private val transactions: SignupTransactionService,
    private val clock: Clock,
    private val auditPort: AuthenticationAuditPort = AuthenticationAuditPort.NO_OP,
) : SignupUseCase {
    /** 가입 토큰·비밀번호를 검증하고 DB 잠금 밖에서 hash한 뒤 짧은 가입 transaction에 전달한다. */
    override fun signup(command: SignupCommand): SignupResult {
        val signupTokenDigest = authenticationSecretPort.digestSignupToken(command.signupToken)
        val preliminaryGrant = signupGrantPort.findByTokenDigest(signupTokenDigest)
        requireUsableGrant(preliminaryGrant, OffsetDateTime.now(clock))
        val passwordHash = passwordCredentialPort.hash(AccountPassword.of(command.password))
        val sessionId = UUID.randomUUID()
        val refreshToken = authenticationSecretPort.generateRefreshToken(sessionId)
        val result =
            transactions.signup(
                PreparedSignup(
                    signupTokenDigest = signupTokenDigest,
                    passwordHash = passwordHash,
                    sessionId = sessionId,
                    refreshToken = refreshToken,
                ),
            )
        auditPort.record(AuthenticationAuditEvent.SignupCompleted(result.accountId, result.loginSessionId))
        return result
    }

    /** 예비 grant가 활성 상태이고 현재 시각에 만료되지 않았는지 잠금 없이 빠르게 확인한다. */
    private fun requireUsableGrant(
        grant: SignupGrantRecord?,
        now: OffsetDateTime,
    ) {
        if (grant == null || grant.status != SignupGrantStatus.ACTIVE || now.isBefore(grant.issuedAt)) {
            throw MateException(AuthenticationErrorCode.SIGNUP_GRANT_INVALID)
        }
        if (!now.isBefore(grant.expiresAt)) {
            throw MateException(AuthenticationErrorCode.SIGNUP_GRANT_EXPIRED)
        }
    }
}

/** BCrypt가 끝난 뒤 가입 transaction으로 넘기는 hash와 일회성 session credential을 비노출 상태로 묶는다. */
class PreparedSignup(
    val signupTokenDigest: String,
    val passwordHash: AccountPasswordHash,
    val sessionId: UUID,
    val refreshToken: GeneratedRefreshToken,
) {
    /** 가입 토큰 digest·비밀번호 hash·refresh token이 로그에 포함되지 않게 한다. */
    override fun toString(): String = "PreparedSignup(sessionId=$sessionId, credentials=[REDACTED])"
}
