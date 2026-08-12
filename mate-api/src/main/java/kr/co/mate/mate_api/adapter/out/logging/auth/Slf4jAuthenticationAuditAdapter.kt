package kr.co.mate.mate_api.adapter.out.logging.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/** 비밀값 없는 인증 event만 고정된 code와 집계 필드로 기록하는 best-effort logger다. */
@Component
class Slf4jAuthenticationAuditAdapter : AuthenticationAuditPort {
    /** 로깅 구현 자체가 실패하더라도 이미 commit된 인증·cleanup 결과에는 영향을 주지 않는다. */
    override fun record(event: AuthenticationAuditEvent) {
        runCatching { write(event) }
            .onFailure { failure ->
                runCatching {
                    AppLog.warn(log, "AUTH_AUDIT_LOG_FAILED", "인증 운영 로그 기록에 실패했습니다. type=${failure.javaClass.simpleName}")
                }
            }
    }

    /** event별 허용된 ID·reason·집계만 메시지로 만들고 원본 command나 credential은 받지 않는다. */
    private fun write(event: AuthenticationAuditEvent) {
        when (event) {
            is AuthenticationAuditEvent.EmailSendFailed ->
                AppLog.warn(log, "EMAIL_VERIFICATION_SEND_FAILED", "verificationId=${event.verificationId}")
            is AuthenticationAuditEvent.EmailRateLimited ->
                AppLog.warn(log, "EMAIL_VERIFICATION_RATE_LIMITED", "reason=${event.reasonCode}")
            is AuthenticationAuditEvent.EmailLocked ->
                AppLog.warn(log, "EMAIL_VERIFICATION_LOCKED", "verificationId=${event.verificationId}")
            is AuthenticationAuditEvent.SignupCompleted ->
                AppLog.info(log, "ACCOUNT_SIGNUP_COMPLETED", "accountId=${event.accountId}, sessionId=${event.sessionId}")
            is AuthenticationAuditEvent.LoginSucceeded ->
                AppLog.info(log, "ACCOUNT_LOGIN_SUCCEEDED", "accountId=${event.accountId}, sessionId=${event.sessionId}")
            is AuthenticationAuditEvent.LoginFailed ->
                AppLog.warn(log, "ACCOUNT_LOGIN_FAILED", "reason=${event.reasonCode}")
            is AuthenticationAuditEvent.WebSessionReplaced ->
                AppLog.info(
                    log,
                    "ACCOUNT_WEB_SESSION_REPLACED",
                    "accountId=${event.accountId}, previousSessionId=${event.previousSessionId}, " +
                        "replacementSessionId=${event.replacementSessionId}",
                )
            is AuthenticationAuditEvent.RefreshTokenMismatch ->
                AppLog.warn(
                    log,
                    "AUTH_REFRESH_TOKEN_MISMATCH",
                    "accountId=${event.accountId}, sessionId=${event.sessionId}",
                )
            is AuthenticationAuditEvent.LogoutCompleted ->
                AppLog.info(log, "ACCOUNT_LOGOUT_COMPLETED", "accountId=${event.accountId}, sessionId=${event.sessionId}")
            is AuthenticationAuditEvent.CleanupCompleted -> {
                val result = event.result
                AppLog.info(
                    log,
                    "AUTH_CLEANUP_COMPLETED",
                    "executedBatches=${result.executedBatches}, maxBatchesReached=${result.maxBatchesReached}, " +
                        "stalePendingFailed=${result.stalePendingFailed}, expiredChallenges=${result.expiredChallenges}, " +
                        "expiredSessionsRevoked=${result.expiredSessionsRevoked}, grantsDeleted=${result.grantsDeleted}, " +
                        "challengesDeleted=${result.challengesDeleted}, countersDeleted=${result.countersDeleted}, " +
                        "sessionsDeleted=${result.sessionsDeleted}",
                )
            }
            is AuthenticationAuditEvent.CleanupFailed ->
                AppLog.error(log, "AUTH_CLEANUP_FAILED", "cleanup 실행 실패 type=${event.errorType}")
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(Slf4jAuthenticationAuditAdapter::class.java)
    }
}
