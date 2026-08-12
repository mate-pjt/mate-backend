package kr.co.mate.mate_api.application.service.auth

import com.nimbusds.jwt.SignedJWT
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.auth.SignupCommand
import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.application.port.input.auth.SignupUseCase
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.PasswordCredentialPort
import kr.co.mate.mate_api.application.port.out.auth.SignupGrantPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.vo.AccountPassword
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.reset
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class SignupFlowIntegrationTest {
    @Autowired
    private lateinit var signupUseCase: SignupUseCase

    @MockitoSpyBean
    private lateinit var secrets: AuthenticationSecretPort

    @Autowired
    private lateinit var accountPort: AccountPort

    @Autowired
    private lateinit var properties: AuthenticationProperties

    @Autowired
    private lateinit var clock: Clock

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoSpyBean
    private lateinit var passwordPort: PasswordCredentialPort

    @MockitoSpyBean
    private lateinit var accessTokenIssuerPort: AccessTokenIssuerPort

    @MockitoSpyBean
    private lateinit var loginSessionPort: AccountLoginSessionPort

    @MockitoSpyBean
    private lateinit var signupGrantPort: SignupGrantPort

    @BeforeEach
    fun setUp() {
        reset(passwordPort, accessTokenIssuerPort, loginSessionPort, signupGrantPort, secrets)
        jdbcTemplate.execute(
            "TRUNCATE TABLE account_login_sessions, signup_grants, email_verification_challenges, accounts RESTART IDENTITY CASCADE",
        )
    }

    @AfterEach
    fun tearDown() {
        reset(passwordPort, accessTokenIssuerPort, loginSessionPort, signupGrantPort, secrets)
    }

    @Test
    fun `signup creates active account web session JWT and consumes the grant without storing raw credentials`() {
        val issued = insertActiveGrant("successful-signup@example.com")

        val result = signupUseCase.signup(SignupCommand(issued.token, "Password1!"))

        val account = row("SELECT * FROM accounts WHERE id = ?", result.accountId)
        val session = row("SELECT * FROM account_login_sessions WHERE id = ?", result.loginSessionId)
        val grant = row("SELECT * FROM signup_grants WHERE id = ?", issued.grantId)
        val jwt = SignedJWT.parse(result.accessToken.value)
        assertThat(account["status"]).isEqualTo("ACTIVE")
        assertThat(asInstant(account["email_verified_at"])).isEqualTo(issued.issuedAt.toInstant())
        assertThat(account["password_hash"].toString()).startsWith("\$2a\$12\$").doesNotContain("Password1!")
        assertThat(session["client_type"]).isEqualTo("WEB")
        assertThat(session["created_at"]).isEqualTo(session["last_refreshed_at"])
        assertThat(asInstant(session["refresh_expires_at"]))
            .isEqualTo(asInstant(session["created_at"]).plus(properties.refreshSessionValidity))
        assertThat(session["revoked_at"]).isNull()
        assertThat(session["revoke_reason"]).isNull()
        assertThat(session["replaced_by_session_id"]).isNull()
        assertThat(session["refresh_token_digest"]).isNotNull().isNotEqualTo(result.refreshToken.value)
        assertThat(session.values).doesNotContain(result.refreshToken.value, issued.token, "Password1!")
        assertThat(grant["token_digest"]).isNull()
        assertThat(grant["consumed_at"]).isEqualTo(session["created_at"])
        assertThat(grant["invalidated_at"]).isNull()
        assertThat(jwt.jwtClaimsSet.issueTime.toInstant())
            .isEqualTo(asInstant(session["created_at"]).truncatedTo(ChronoUnit.SECONDS))
        assertThat(jwt.jwtClaimsSet.expirationTime.toInstant())
            .isEqualTo(asInstant(session["created_at"]).plusSeconds(30L * 60L).truncatedTo(ChronoUnit.SECONDS))
        assertThat(result.toString()).doesNotContain(result.accessToken.value, result.refreshToken.value)
    }

    @Test
    fun `two concurrent requests using the same signup token allow only one account and session`() {
        val issued = insertActiveGrant("concurrent-signup@example.com")
        val barrier = CyclicBarrier(2)
        val passwordTarget = AopTestUtils.getUltimateTargetObject<PasswordCredentialPort>(passwordPort)
        doAnswer { invocation ->
            barrier.await(10, TimeUnit.SECONDS)
            invocation.callRealMethod()
        }.`when`(passwordTarget).hash(anyPassword())

        val executor = Executors.newFixedThreadPool(2)
        try {
            val results =
                listOf(1, 2)
                    .map {
                        executor.submit<Result<SignupResult>> {
                            runCatching { signupUseCase.signup(SignupCommand(issued.token, "Password1!")) }
                        }
                    }.map { it.get(30, TimeUnit.SECONDS) }

            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.count { it.exceptionOrNull() is MateException }).isEqualTo(1)
        } finally {
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
        assertThat(count("accounts")).isEqualTo(1)
        assertThat(count("account_login_sessions")).isEqualTo(1)
        assertThat(row("SELECT * FROM signup_grants WHERE id = ?", issued.grantId)["consumed_at"]).isNotNull()
    }

    @Test
    fun `grant expiring during bcrypt is rejected by transaction revalidation`() {
        val issued = insertActiveGrant("expires-during-bcrypt@example.com")
        mutateGrantDuringHash {
            jdbcTemplate.update("UPDATE signup_grants SET expires_at = ?, updated_at = ? WHERE id = ?", now(), now(), issued.grantId)
        }

        assertSignupFailure(issued.token, AuthenticationErrorCode.SIGNUP_GRANT_EXPIRED)
        assertNoSignupRows()
    }

    @Test
    fun `grant consumed during bcrypt is rejected by transaction revalidation`() {
        val issued = insertActiveGrant("consumed-during-bcrypt@example.com")
        mutateGrantDuringHash {
            jdbcTemplate.update(
                "UPDATE signup_grants SET token_digest = NULL, consumed_at = ?, updated_at = ? WHERE id = ?",
                now(),
                now(),
                issued.grantId,
            )
        }

        assertSignupFailure(issued.token, AuthenticationErrorCode.SIGNUP_GRANT_INVALID)
        assertNoSignupRows()
    }

    @Test
    fun `grant invalidated during bcrypt is rejected by transaction revalidation`() {
        val issued = insertActiveGrant("invalidated-during-bcrypt@example.com")
        mutateGrantDuringHash {
            jdbcTemplate.update(
                "UPDATE signup_grants SET token_digest = NULL, invalidated_at = ?, updated_at = ? WHERE id = ?",
                now(),
                now(),
                issued.grantId,
            )
        }

        assertSignupFailure(issued.token, AuthenticationErrorCode.SIGNUP_GRANT_INVALID)
        assertNoSignupRows()
    }

    @Test
    fun `account email conflict leaves session absent and grant active`() {
        val issued = insertActiveGrant("duplicate-account@example.com")
        accountPort.insert(
            AccountInsertCommand(
                Email.of("duplicate-account@example.com"),
                "existing-bcrypt-hash",
                null,
                null,
                null,
                issued.issuedAt,
                false,
                AccountStatus.ACTIVE,
                now(),
            ),
        )

        assertThatThrownBy { signupUseCase.signup(SignupCommand(issued.token, "Password1!")) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.EMAIL_ALREADY_REGISTERED)
                assertThat(it.cause).isNull()
            }
        assertThat(count("accounts")).isEqualTo(1)
        assertThat(count("account_login_sessions")).isZero()
        assertGrantActive(issued)
    }

    @Test
    fun `session persistence failure rolls back account and grant consumption`() {
        val issued = insertActiveGrant("session-rollback@example.com")
        val target = AopTestUtils.getUltimateTargetObject<AccountLoginSessionPort>(loginSessionPort)
        doThrow(IllegalStateException("session insert failed")).`when`(target).insert(anySessionInsert())

        assertThatThrownBy { signupUseCase.signup(SignupCommand(issued.token, "Password1!")) }
            .isInstanceOf(IllegalStateException::class.java)
        assertNoSignupRows()
        assertGrantActive(issued)
    }

    @Test
    fun `JWT issue failure rolls back account session and grant consumption`() {
        val issued = insertActiveGrant("jwt-rollback@example.com")
        val target = AopTestUtils.getUltimateTargetObject<AccessTokenIssuerPort>(accessTokenIssuerPort)
        doThrow(IllegalStateException("JWT issue failed")).`when`(target).issue(anyAccessIssue())

        assertThatThrownBy { signupUseCase.signup(SignupCommand(issued.token, "Password1!")) }
            .isInstanceOf(IllegalStateException::class.java)
        assertNoSignupRows()
        assertGrantActive(issued)
    }

    @Test
    fun `grant consume persistence failure rolls back account and session`() {
        val issued = insertActiveGrant("grant-rollback@example.com")
        val target = AopTestUtils.getUltimateTargetObject<SignupGrantPort>(signupGrantPort)
        doReturn(false).`when`(target).update(anyGrantUpdate())

        assertThatThrownBy { signupUseCase.signup(SignupCommand(issued.token, "Password1!")) }
            .isInstanceOf(MateException::class.java)
        assertNoSignupRows()
        assertGrantActive(issued)
    }

    @Test
    fun signup_refreshTokenSessionMismatch_rollsBackAccountSessionAndGrantConsumption() {
        val issued = insertActiveGrant("session-mismatch@example.com")
        val wrongSessionId = UUID.randomUUID()
        doAnswer {
            GeneratedRefreshToken(
                wrongSessionId,
                "$wrongSessionId.${"R".repeat(43)}",
                "wrong-session-refresh-digest",
            )
        }.`when`(secrets).generateRefreshToken(anyUuid())

        assertThatThrownBy { signupUseCase.signup(SignupCommand(issued.token, "Password1!")) }
            .isInstanceOf(IllegalStateException::class.java)
        assertNoSignupRows()
        assertGrantActive(issued)
    }

    private fun mutateGrantDuringHash(mutation: () -> Unit) {
        val target = AopTestUtils.getUltimateTargetObject<PasswordCredentialPort>(passwordPort)
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            mutation()
            result
        }.`when`(target).hash(anyPassword())
    }

    private fun assertSignupFailure(
        token: String,
        errorCode: AuthenticationErrorCode,
    ) {
        assertThatThrownBy { signupUseCase.signup(SignupCommand(token, "Password1!")) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(errorCode) }
    }

    private fun assertNoSignupRows() {
        assertThat(count("accounts")).isZero()
        assertThat(count("account_login_sessions")).isZero()
    }

    private fun assertGrantActive(issued: IssuedGrant) {
        val grant = row("SELECT * FROM signup_grants WHERE id = ?", issued.grantId)
        assertThat(grant["token_digest"]).isEqualTo(issued.digest)
        assertThat(grant["consumed_at"]).isNull()
        assertThat(grant["invalidated_at"]).isNull()
    }

    private fun insertActiveGrant(emailValue: String): IssuedGrant {
        val email = Email.of(emailValue)
        val token = secrets.generateSignupToken()
        val verificationId = UUID.randomUUID()
        val grantId = UUID.randomUUID()
        val issuedAt = now().minusMinutes(1).truncatedTo(ChronoUnit.MICROS)
        val sentAt = issuedAt.minusSeconds(1)
        jdbcTemplate.update(
            """
            INSERT INTO email_verification_challenges (
                id, email, code_digest, status, failed_attempt_count, requested_at,
                sent_at, expires_at, completed_at, created_at, updated_at
            ) VALUES (?, ?, NULL, 'VERIFIED', 0, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            verificationId,
            email.value,
            sentAt.minusSeconds(1),
            sentAt,
            sentAt.plusMinutes(3),
            issuedAt,
            sentAt.minusSeconds(1),
            issuedAt,
        )
        jdbcTemplate.update(
            """
            INSERT INTO signup_grants (
                id, verification_challenge_id, email, token_digest, issued_at, expires_at,
                consumed_at, invalidated_at, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, NULL, NULL, ?, ?)
            """.trimIndent(),
            grantId,
            verificationId,
            email.value,
            token.digest,
            issuedAt,
            issuedAt.plusMinutes(10),
            issuedAt,
            issuedAt,
        )
        return IssuedGrant(grantId, token.value, token.digest, issuedAt)
    }

    private fun row(
        sql: String,
        id: Any,
    ): Map<String, Any?> = jdbcTemplate.queryForMap(sql, id)

    private fun count(table: String): Int = requireNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $table", Int::class.java))

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    private fun asInstant(value: Any?): Instant =
        when (value) {
            is OffsetDateTime -> value.toInstant()
            is Timestamp -> value.toInstant()
            else -> error("지원하지 않는 DB 시각 타입입니다: ${value?.javaClass?.name}")
        }

    private fun anyPassword(): AccountPassword {
        any<AccountPassword>()
        return AccountPassword.of("Matcher1!")
    }

    private fun anySessionInsert(): AccountLoginSessionInsertCommand {
        any<AccountLoginSessionInsertCommand>()
        val at = now()
        return AccountLoginSessionInsertCommand(
            UUID.randomUUID(),
            1L,
            kr.co.mate.mate_api.domain.auth.enums.AuthClientType.WEB,
            "d",
            at.plusDays(7),
            at,
            null,
            null,
            null,
            at,
        )
    }

    private fun anyAccessIssue(): AccessTokenIssueCommand {
        any<AccessTokenIssueCommand>()
        return AccessTokenIssueCommand(1L, UUID.randomUUID(), now())
    }

    private fun anyGrantUpdate(): SignupGrantUpdateCommand {
        any<SignupGrantUpdateCommand>()
        return SignupGrantUpdateCommand(UUID.randomUUID(), null, now(), null, now())
    }

    private fun anyUuid(): UUID {
        any<UUID>()
        return UUID.randomUUID()
    }

    private class IssuedGrant(
        val grantId: UUID,
        val token: String,
        val digest: String,
        val issuedAt: OffsetDateTime,
    )
}
