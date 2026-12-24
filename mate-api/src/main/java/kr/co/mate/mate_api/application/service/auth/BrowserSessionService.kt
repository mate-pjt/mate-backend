package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.LogoutCommand
import kr.co.mate.mate_api.application.port.input.auth.LogoutUseCase
import kr.co.mate.mate_api.application.port.input.auth.RefreshCommand
import kr.co.mate.mate_api.application.port.input.auth.RefreshResult
import kr.co.mate.mate_api.application.port.input.auth.RefreshUseCase
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** DB 잠금 전에 refresh cookie 형식과 session 조회 키를 확인하고 transaction 결과를 외부 오류로 변환한다. */
@Service
class BrowserSessionService(
    private val secrets: AuthenticationSecretPort,
    private val loginSessionPort: AccountLoginSessionPort,
    private val transactions: BrowserSessionTransactionService,
    private val auditPort: AuthenticationAuditPort = AuthenticationAuditPort.NO_OP,
) : RefreshUseCase,
    LogoutUseCase {
    /** 비잠금 session 조회 후 새 credential을 준비하고 잠금 transaction에서 회전 결과를 확정한다. */
    override fun refresh(command: RefreshCommand): RefreshResult {
        val currentToken = command.refreshToken ?: throw MateException(AuthenticationErrorCode.SESSION_INVALID)
        val submitted = secrets.parseRefreshToken(currentToken) ?: throw MateException(AuthenticationErrorCode.SESSION_INVALID)
        val preview =
            loginSessionPort.findById(submitted.sessionId)
                ?: throw MateException(AuthenticationErrorCode.SESSION_INVALID)
        val replacement = secrets.nextRefreshToken(currentToken)
        return when (val outcome = transactions.refresh(PreparedRefresh(preview.accountId, currentToken, submitted, replacement))) {
            is BrowserRefreshOutcome.Succeeded -> outcome.result
            BrowserRefreshOutcome.SessionReplaced -> throw MateException(AuthenticationErrorCode.SESSION_REPLACED)
            BrowserRefreshOutcome.SessionInvalid -> throw MateException(AuthenticationErrorCode.SESSION_INVALID)
            BrowserRefreshOutcome.RefreshTokenMismatch -> {
                auditPort.record(AuthenticationAuditEvent.RefreshTokenMismatch(preview.accountId, submitted.sessionId))
                throw MateException(AuthenticationErrorCode.SESSION_INVALID)
            }
            BrowserRefreshOutcome.AccountNotActive ->
                throw MateException(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        }
    }

    /** cookie가 없거나 형식·session ID가 잘못된 요청은 DB를 변경하지 않는 멱등 성공으로 끝낸다. */
    override fun logout(command: LogoutCommand) {
        val currentToken = command.refreshToken ?: return
        val submitted = secrets.parseRefreshToken(currentToken) ?: return
        val preview = loginSessionPort.findById(submitted.sessionId) ?: return
        val replacement = secrets.nextRefreshToken(currentToken)
        if (transactions.logout(PreparedLogout(preview.accountId, submitted, replacement))) {
            auditPort.record(AuthenticationAuditEvent.LogoutCompleted(preview.accountId, submitted.sessionId))
        }
    }
}

/** Refresh 회전 transaction에 필요한 Account ID와 제출·교체 credential을 비노출 상태로 전달한다. */
class PreparedRefresh(
    val accountId: Long,
    val currentToken: String,
    val submitted: ParsedRefreshToken,
    val replacement: GeneratedRefreshToken,
) {
    /** 제출·교체 digest와 refresh token 원문이 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String = "PreparedRefresh(accountId=$accountId, sessionId=${submitted.sessionId}, credentials=[REDACTED])"
}

/** Logout transaction에 필요한 Account ID와 제출 credential, 방금 교체됐는지 확인할 다음 credential을 비노출 상태로 전달한다. */
class PreparedLogout(
    val accountId: Long,
    val submitted: ParsedRefreshToken,
    val replacement: GeneratedRefreshToken,
) {
    /** 제출·다음 credential이 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String = "PreparedLogout(accountId=$accountId, sessionId=${submitted.sessionId}, credential=[REDACTED])"
}
