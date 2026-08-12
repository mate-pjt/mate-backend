package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthCleanupResult
import java.util.UUID

/** 인증 결과와 상태 전이를 비밀값 없는 best-effort 운영 로그로 전달하는 경계다. */
fun interface AuthenticationAuditPort {
    /** 로그 실패가 인증 transaction이나 API 결과에 영향을 주지 않도록 adapter가 예외를 외부로 전파하지 않는다. */
    fun record(event: AuthenticationAuditEvent)

    companion object {
        /** 단위 테스트와 로그가 필요 없는 실행 경계에서 사용할 무동작 구현이다. */
        val NO_OP = AuthenticationAuditPort { }
    }
}

/** logger에 command·request·entity 대신 전달할 수 있는 안전한 인증 운영 event다. */
sealed interface AuthenticationAuditEvent {
    data class EmailSendFailed(
        val verificationId: UUID,
    ) : AuthenticationAuditEvent

    data class EmailRateLimited(
        val reasonCode: String,
    ) : AuthenticationAuditEvent

    data class EmailLocked(
        val verificationId: UUID,
    ) : AuthenticationAuditEvent

    data class SignupCompleted(
        val accountId: Long,
        val sessionId: UUID,
    ) : AuthenticationAuditEvent

    data class LoginSucceeded(
        val accountId: Long,
        val sessionId: UUID,
    ) : AuthenticationAuditEvent

    data class LoginFailed(
        val reasonCode: String,
    ) : AuthenticationAuditEvent

    data class WebSessionReplaced(
        val accountId: Long,
        val previousSessionId: UUID,
        val replacementSessionId: UUID,
    ) : AuthenticationAuditEvent

    data class RefreshTokenMismatch(
        val accountId: Long,
        val sessionId: UUID,
    ) : AuthenticationAuditEvent

    data class LogoutCompleted(
        val accountId: Long,
        val sessionId: UUID,
    ) : AuthenticationAuditEvent

    data class CleanupCompleted(
        val result: AuthCleanupResult,
    ) : AuthenticationAuditEvent

    data class CleanupFailed(
        val errorType: String,
    ) : AuthenticationAuditEvent
}
