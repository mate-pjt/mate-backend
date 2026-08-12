package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.result.AccountAuthenticationCredentialRecord
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.auth.result.AccountPasswordHash
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.SignupGrantRecord
import kr.co.mate.mate_api.application.service.auth.LoginTransactionOutcome
import kr.co.mate.mate_api.application.service.auth.PreparedEmailVerification
import kr.co.mate.mate_api.application.service.auth.PreparedLogout
import kr.co.mate.mate_api.application.service.auth.PreparedRefresh
import kr.co.mate.mate_api.application.service.auth.PreparedSignup
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.auth.enums.SignupGrantStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID

class AuthenticationSecretBearingTypesTest {
    @Test
    fun `persistence commands and records redact every password hash and token digest`() {
        val at = OffsetDateTime.parse("2026-08-10T00:00:00Z")
        val id = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val challengeId = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val email = Email.of("redaction@example.com")
        val values =
            listOf(
                SECRET_SIGNUP_INSERT to
                    SignupGrantInsertCommand(id, challengeId, email, SECRET_SIGNUP_INSERT, at, at.plusMinutes(10), null, null, at),
                SECRET_SIGNUP_UPDATE to SignupGrantUpdateCommand(id, SECRET_SIGNUP_UPDATE, null, null, at),
                SECRET_SIGNUP_RECORD to
                    SignupGrantRecord(
                        id,
                        challengeId,
                        email,
                        SECRET_SIGNUP_RECORD,
                        at,
                        at.plusMinutes(10),
                        null,
                        null,
                        SignupGrantStatus.ACTIVE,
                        at,
                        at,
                    ),
                SECRET_SESSION_INSERT to
                    AccountLoginSessionInsertCommand(
                        id,
                        1L,
                        AuthClientType.WEB,
                        SECRET_SESSION_INSERT,
                        at.plusDays(7),
                        at,
                        null,
                        null,
                        null,
                        at,
                    ),
                SECRET_SESSION_UPDATE to AccountLoginSessionUpdateCommand(id, SECRET_SESSION_UPDATE, at, null, null, null, at),
                SECRET_SESSION_RECORD to
                    AccountLoginSessionRecord(
                        id,
                        1L,
                        AuthClientType.WEB,
                        SECRET_SESSION_RECORD,
                        at.plusDays(7),
                        at,
                        null,
                        null,
                        null,
                        at,
                        at,
                    ),
                SECRET_ACCOUNT_INSERT to
                    AccountInsertCommand(email, SECRET_ACCOUNT_INSERT, null, null, null, at, false, AccountStatus.ACTIVE, at),
                SECRET_ACCOUNT_RECORD to
                    AccountRecord(
                        1L,
                        email,
                        SECRET_ACCOUNT_RECORD,
                        null,
                        null,
                        null,
                        at,
                        false,
                        AccountStatus.ACTIVE,
                        at,
                        at,
                        null,
                    ),
                SECRET_AUTHENTICATION_RECORD to
                    AccountAuthenticationCredentialRecord(1L, SECRET_AUTHENTICATION_RECORD, AccountStatus.ACTIVE),
            )

        values.forEach { (secret, value) ->
            assertThat(value.toString())
                .describedAs(value.javaClass.simpleName)
                .contains("[REDACTED]")
                .doesNotContain(secret)
        }
    }

    @Test
    fun `prepared credential holders redact code token digest and password hash`() {
        val id = UUID.fromString("00000000-0000-0000-0000-000000000010")
        val email = Email.of("prepared-redaction@example.com")
        val submitted = ParsedRefreshToken(id, SECRET_SUBMITTED_REFRESH_DIGEST)
        val preparedValues =
            listOf(
                PreparedEmailVerification(
                    id,
                    email,
                    GeneratedVerificationCode(SECRET_CODE, SECRET_CODE_DIGEST),
                    null,
                ),
                PreparedSignup(
                    SECRET_SIGNUP_DIGEST,
                    AccountPasswordHash(SECRET_PASSWORD_HASH),
                    id,
                    GeneratedRefreshToken(id, SECRET_REFRESH_TOKEN, SECRET_REFRESH_DIGEST),
                ),
                PreparedRefresh(
                    1L,
                    submitted,
                    GeneratedRefreshToken(id, SECRET_REPLACEMENT_REFRESH_TOKEN, SECRET_REPLACEMENT_REFRESH_DIGEST),
                ),
                PreparedLogout(1L, submitted),
            )
        val secrets =
            listOf(
                SECRET_CODE,
                SECRET_CODE_DIGEST,
                SECRET_SIGNUP_DIGEST,
                SECRET_PASSWORD_HASH,
                SECRET_REFRESH_TOKEN,
                SECRET_REFRESH_DIGEST,
                SECRET_SUBMITTED_REFRESH_DIGEST,
                SECRET_REPLACEMENT_REFRESH_TOKEN,
                SECRET_REPLACEMENT_REFRESH_DIGEST,
            )

        preparedValues.forEach { value ->
            assertThat(value.toString())
                .describedAs(value.javaClass.simpleName)
                .contains("[REDACTED]")
                .doesNotContain(*secrets.toTypedArray())
        }
    }

    @Test
    fun `signup credential wrappers expose required fields but redact token values`() {
        val expiresAt = OffsetDateTime.parse("2026-08-10T00:30:00Z")
        val sessionId = UUID.fromString("00000000-0000-0000-0000-000000000020")
        val access = AuthenticationAccessToken(SECRET_ACCESS_TOKEN, expiresAt)
        val refresh = BrowserRefreshToken(sessionId, SECRET_REFRESH_TOKEN)

        assertThat(access.value).isEqualTo(SECRET_ACCESS_TOKEN)
        assertThat(access.expiresAt).isEqualTo(expiresAt)
        assertThat(access.toString()).contains(expiresAt.toString()).doesNotContain(SECRET_ACCESS_TOKEN)
        assertThat(refresh.sessionId).isEqualTo(sessionId)
        assertThat(refresh.value).isEqualTo(SECRET_REFRESH_TOKEN)
        assertThat(refresh.toString()).contains(sessionId.toString()).doesNotContain(SECRET_REFRESH_TOKEN)
    }

    @Test
    fun `successful login outcome defaults to no replaced session and keeps nested credentials redacted`() {
        val expiresAt = OffsetDateTime.parse("2026-08-10T00:30:00Z")
        val sessionId = UUID.fromString("00000000-0000-0000-0000-000000000030")
        val result =
            LoginResult(
                accountId = 1L,
                email = Email.of("login-redaction@example.com"),
                loginSessionId = sessionId,
                accessToken = AuthenticationAccessToken(SECRET_ACCESS_TOKEN, expiresAt),
                refreshToken = BrowserRefreshToken(sessionId, SECRET_REFRESH_TOKEN),
                refreshExpiresAt = expiresAt,
                companyMembership = null,
            )

        val outcome = LoginTransactionOutcome.Succeeded(result)

        assertThat(outcome.result).isSameAs(result)
        assertThat(outcome.replacedSessionId).isNull()
        assertThat(outcome.toString()).contains("replacedSessionId=null", "[REDACTED]")
        assertThat(outcome.toString()).doesNotContain(SECRET_ACCESS_TOKEN, SECRET_REFRESH_TOKEN)
    }

    private companion object {
        const val SECRET_SIGNUP_INSERT = "SENTINEL_SIGNUP_INSERT_DIGEST"
        const val SECRET_SIGNUP_UPDATE = "SENTINEL_SIGNUP_UPDATE_DIGEST"
        const val SECRET_SIGNUP_RECORD = "SENTINEL_SIGNUP_RECORD_DIGEST"
        const val SECRET_SESSION_INSERT = "SENTINEL_SESSION_INSERT_DIGEST"
        const val SECRET_SESSION_UPDATE = "SENTINEL_SESSION_UPDATE_DIGEST"
        const val SECRET_SESSION_RECORD = "SENTINEL_SESSION_RECORD_DIGEST"
        const val SECRET_ACCOUNT_INSERT = "SENTINEL_ACCOUNT_INSERT_BCRYPT_HASH"
        const val SECRET_ACCOUNT_RECORD = "SENTINEL_ACCOUNT_RECORD_BCRYPT_HASH"
        const val SECRET_AUTHENTICATION_RECORD = "SENTINEL_AUTHENTICATION_RECORD_BCRYPT_HASH"
        const val SECRET_CODE = "9371"
        const val SECRET_CODE_DIGEST = "SENTINEL_CODE_DIGEST"
        const val SECRET_SIGNUP_DIGEST = "SENTINEL_PREPARED_SIGNUP_DIGEST"
        const val SECRET_PASSWORD_HASH = "SENTINEL_PREPARED_BCRYPT_HASH"
        const val SECRET_REFRESH_TOKEN = "00000000-0000-0000-0000-000000000010.SENTINEL_REFRESH_TOKEN"
        const val SECRET_REFRESH_DIGEST = "SENTINEL_REFRESH_DIGEST"
        const val SECRET_SUBMITTED_REFRESH_DIGEST = "SENTINEL_SUBMITTED_REFRESH_DIGEST"
        const val SECRET_REPLACEMENT_REFRESH_TOKEN = "SENTINEL_REPLACEMENT_REFRESH_TOKEN"
        const val SECRET_REPLACEMENT_REFRESH_DIGEST = "SENTINEL_REPLACEMENT_REFRESH_DIGEST"
        const val SECRET_ACCESS_TOKEN = "SENTINEL_ACCESS_JWT"
    }
}
