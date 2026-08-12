package kr.co.mate.mate_api.adapter.out.logging.auth

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import kr.co.mate.mate_api.application.port.input.auth.AuthCleanupResult
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.util.UUID

class Slf4jAuthenticationAuditAdapterTest {
    private val logger = LoggerFactory.getLogger(Slf4jAuthenticationAuditAdapter::class.java) as Logger
    private val appender = ListAppender<ILoggingEvent>()
    private val adapter = Slf4jAuthenticationAuditAdapter()

    @BeforeEach
    fun attachAppender() {
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun detachAppender() {
        logger.detachAppender(appender)
        appender.stop()
    }

    @Test
    fun `every audit event emits its approved code with identifiers or aggregate counts only`() {
        EVENTS.forEach(adapter::record)

        val messages = appender.list.map { it.formattedMessage }
        assertThat(messages).hasSize(EXPECTED_CODES.size)
        EXPECTED_CODES.forEach { code -> assertThat(messages).anyMatch { it.contains("[$code]") } }
        assertThat(messages.joinToString("\n"))
            .contains("accountId=7", "sessionId=$SESSION_ID", "executedBatches=2", "reason=SAFE_REASON")
            .doesNotContain(SECRET, "password=", "digest=", "signupToken=", "refreshToken=", "127.0.0.1")
    }

    private companion object {
        private const val SECRET = "audit-secret-must-not-appear"
        private val SESSION_ID = UUID.fromString("00000000-0000-0000-0000-000000000071")
        private val PREVIOUS_SESSION_ID = UUID.fromString("00000000-0000-0000-0000-000000000070")
        private val VERIFICATION_ID = UUID.fromString("00000000-0000-0000-0000-000000000073")
        private val CLEANUP_RESULT = AuthCleanupResult(2, true, 1, 2, 3, 4, 5, 6, 7)
        private val EVENTS =
            listOf(
                AuthenticationAuditEvent.EmailSendFailed(VERIFICATION_ID),
                AuthenticationAuditEvent.EmailRateLimited("SAFE_REASON"),
                AuthenticationAuditEvent.EmailLocked(VERIFICATION_ID),
                AuthenticationAuditEvent.SignupCompleted(7, SESSION_ID),
                AuthenticationAuditEvent.LoginSucceeded(7, SESSION_ID),
                AuthenticationAuditEvent.LoginFailed("SAFE_REASON"),
                AuthenticationAuditEvent.WebSessionReplaced(7, PREVIOUS_SESSION_ID, SESSION_ID),
                AuthenticationAuditEvent.RefreshTokenMismatch(7, SESSION_ID),
                AuthenticationAuditEvent.LogoutCompleted(7, SESSION_ID),
                AuthenticationAuditEvent.CleanupCompleted(CLEANUP_RESULT),
                AuthenticationAuditEvent.CleanupFailed("IllegalStateException"),
            )
        private val EXPECTED_CODES =
            listOf(
                "EMAIL_VERIFICATION_SEND_FAILED",
                "EMAIL_VERIFICATION_RATE_LIMITED",
                "EMAIL_VERIFICATION_LOCKED",
                "ACCOUNT_SIGNUP_COMPLETED",
                "ACCOUNT_LOGIN_SUCCEEDED",
                "ACCOUNT_LOGIN_FAILED",
                "ACCOUNT_WEB_SESSION_REPLACED",
                "AUTH_REFRESH_TOKEN_MISMATCH",
                "ACCOUNT_LOGOUT_COMPLETED",
                "AUTH_CLEANUP_COMPLETED",
                "AUTH_CLEANUP_FAILED",
            )
    }
}
