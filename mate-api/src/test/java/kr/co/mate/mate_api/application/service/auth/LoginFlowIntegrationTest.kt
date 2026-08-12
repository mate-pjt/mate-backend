package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.auth.LoginCommand
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.input.auth.LoginUseCase
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.PasswordCredentialPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import kr.co.mate.mate_api.domain.auth.vo.AccountPassword
import kr.co.mate.mate_api.domain.auth.vo.LoginPassword
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.nullable
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.reset
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import java.time.Clock
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class LoginFlowIntegrationTest {
    @Autowired
    private lateinit var loginUseCase: LoginUseCase

    @Autowired
    private lateinit var accountPort: AccountPort

    @MockitoSpyBean
    private lateinit var passwordPort: PasswordCredentialPort

    @MockitoSpyBean
    private lateinit var accessTokenIssuerPort: AccessTokenIssuerPort

    @MockitoSpyBean
    private lateinit var companyMembershipPort: CompanyMembershipPort

    @Autowired
    private lateinit var secrets: AuthenticationSecretPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var clock: Clock

    @BeforeEach
    fun setUp() {
        reset(passwordPort, accessTokenIssuerPort, companyMembershipPort)
        jdbcTemplate.execute(
            "TRUNCATE TABLE account_login_sessions, auth_rate_limit_counters, company_memberships, accounts RESTART IDENTITY CASCADE",
        )
    }

    @AfterEach
    fun tearDown() {
        reset(passwordPort, accessTokenIssuerPort, companyMembershipPort)
    }

    @Test
    fun `six concurrent failures admit only five bcrypt checks and rate limit the excess request`() {
        val fiveBcryptChecksStarted = CountDownLatch(5)
        val releaseBcryptChecks = CountDownLatch(1)
        val target = AopTestUtils.getUltimateTargetObject<PasswordCredentialPort>(passwordPort)
        doAnswer {
            fiveBcryptChecksStarted.countDown()
            check(releaseBcryptChecks.await(10, TimeUnit.SECONDS)) { "허용된 BCrypt 검증이 해제되지 않았습니다." }
            false
        }.`when`(target).matchesForLogin(anyLoginPassword(), nullable(String::class.java))

        val executor = Executors.newFixedThreadPool(6)
        try {
            val futures =
                (1..6)
                    .map {
                        executor.submit<AuthenticationErrorCode> {
                            loginError("missing@example.com", "Wrong123!")
                        }
                    }
            assertThat(fiveBcryptChecksStarted.await(10, TimeUnit.SECONDS)).isTrue()
            releaseBcryptChecks.countDown()
            val results = futures.map { it.get(30, TimeUnit.SECONDS) }

            assertThat(results.count { it == AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS }).isEqualTo(5)
            assertThat(results.count { it == AuthenticationErrorCode.LOGIN_RATE_LIMITED }).isEqualTo(1)
        } finally {
            releaseBcryptChecks.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
        assertThat(counter(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE)).isEqualTo(5)
        assertThat(counter(AuthRateLimitScope.IP_LOGIN_FAILURE)).isEqualTo(5)
        assertThat(counter(AuthRateLimitScope.EMAIL_IP_LOGIN_ATTEMPT)).isEqualTo(5)
        assertThat(counter(AuthRateLimitScope.IP_LOGIN_ATTEMPT)).isEqualTo(5)
        verify(target, times(5)).matchesForLogin(anyLoginPassword(), nullable(String::class.java))
    }

    @Test
    fun `oversized policy violating password uses dummy bcrypt once and returns unauthorized without leaking raw value`() {
        val oversized = "가".repeat(100)
        val target = AopTestUtils.getUltimateTargetObject<PasswordCredentialPort>(passwordPort)

        assertThat(loginError("missing-oversized@example.com", oversized))
            .isEqualTo(AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS)

        verify(target).matchesForLogin(anyLoginPassword(), nullable(String::class.java))
        assertThat(counter(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE)).isEqualTo(1)
        assertThat(counter(AuthRateLimitScope.IP_LOGIN_FAILURE)).isEqualTo(1)
        assertThat(LoginPassword.of(oversized).toString()).doesNotContain(oversized)
    }

    @Test
    fun `successful login resets only email ip counter and keeps ip wide failure count`() {
        insertAccount("counter-login@example.com")
        assertThat(loginError("counter-login@example.com", "Wrong123!")).isEqualTo(AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS)

        val result = login("counter-login@example.com", PASSWORD)

        assertThat(counter(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE)).isZero()
        assertThat(counter(AuthRateLimitScope.IP_LOGIN_FAILURE)).isEqualTo(1)
        assertThat(result.companyMembership).isNull()
        val session = session(result.loginSessionId.toString())
        assertThat(session["refresh_token_digest"]).isNotNull().isNotEqualTo(result.refreshToken.value)
    }

    @Test
    fun `hash changed after bcrypt records failure without creating a session`() {
        val accountId = insertAccount("hash-race@example.com")
        val target = AopTestUtils.getUltimateTargetObject<PasswordCredentialPort>(passwordPort)
        doAnswer { invocation ->
            val matched = invocation.callRealMethod()
            jdbcTemplate
                .update(
                    "UPDATE accounts SET password_hash = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                    "changed-hash",
                    accountId,
                )
            matched
        }.`when`(target).matchesForLogin(anyLoginPassword(), anyString())

        assertThat(loginError("hash-race@example.com", PASSWORD)).isEqualTo(AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS)

        assertThat(count("account_login_sessions")).isZero()
        assertThat(counter(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE)).isEqualTo(1)
        assertThat(counter(AuthRateLimitScope.IP_LOGIN_FAILURE)).isEqualTo(1)
    }

    @Test
    fun `inactive account wrong password increments counters but matching password keeps them unchanged`() {
        val accountId = insertAccount("inactive-login@example.com")
        jdbcTemplate.update("UPDATE accounts SET status = 'SUSPENDED', updated_at = CURRENT_TIMESTAMP WHERE id = ?", accountId)

        assertThat(loginError("inactive-login@example.com", "Wrong123!")).isEqualTo(AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS)
        assertThat(counter(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE)).isEqualTo(1)
        assertThat(counter(AuthRateLimitScope.IP_LOGIN_FAILURE)).isEqualTo(1)

        assertThat(loginError("inactive-login@example.com", PASSWORD))
            .isEqualTo(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        assertThat(counter(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE)).isEqualTo(1)
        assertThat(counter(AuthRateLimitScope.IP_LOGIN_FAILURE)).isEqualTo(1)
        assertThat(count("account_login_sessions")).isZero()
    }

    @Test
    fun `two concurrent successful logins leave exactly one active web session`() {
        insertAccount("concurrent-login@example.com")
        val barrier = CyclicBarrier(2)
        val target = AopTestUtils.getUltimateTargetObject<PasswordCredentialPort>(passwordPort)
        doAnswer { invocation ->
            val matched = invocation.callRealMethod()
            barrier.await(10, TimeUnit.SECONDS)
            matched
        }.`when`(target).matchesForLogin(anyLoginPassword(), anyString())

        val executor = Executors.newFixedThreadPool(2)
        try {
            val results =
                (1..2)
                    .map {
                        executor.submit<LoginResult> { login("concurrent-login@example.com", PASSWORD) }
                    }.map { it.get(30, TimeUnit.SECONDS) }
            assertThat(results).hasSize(2)
        } finally {
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
        assertThat(count("account_login_sessions")).isEqualTo(2)
        assertThat(countWhere("account_login_sessions", "revoked_at IS NULL")).isEqualTo(1)
        assertThat(countWhere("account_login_sessions", "revoke_reason = 'REPLACED_BY_NEW_LOGIN'")).isEqualTo(1)
    }

    @Test
    fun `jwt failure rolls back previous session replacement and new session insert`() {
        insertAccount("jwt-rollback-login@example.com")
        val original = login("jwt-rollback-login@example.com", PASSWORD)
        val target = AopTestUtils.getUltimateTargetObject<AccessTokenIssuerPort>(accessTokenIssuerPort)
        doThrow(IllegalStateException("JWT issue failed")).`when`(target).issue(anyAccessCommand())

        assertThatThrownBy { login("jwt-rollback-login@example.com", PASSWORD) }
            .isInstanceOf(IllegalStateException::class.java)

        assertThat(count("account_login_sessions")).isEqualTo(1)
        val originalSession = session(original.loginSessionId.toString())
        assertThat(originalSession["revoked_at"]).isNull()
        assertThat(originalSession["refresh_token_digest"]).isNotNull()
    }

    @Test
    fun `membership failure rolls back session replacement and successful counter reset`() {
        insertAccount("membership-rollback-login@example.com")
        val original = login("membership-rollback-login@example.com", PASSWORD)
        assertThat(loginError("membership-rollback-login@example.com", "Wrong123!"))
            .isEqualTo(AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS)
        assertThat(counter(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE)).isEqualTo(1)
        val target = AopTestUtils.getUltimateTargetObject<CompanyMembershipPort>(companyMembershipPort)
        doThrow(IllegalStateException("membership read failed")).`when`(target).findActiveByAccountId(original.accountId)

        assertThatThrownBy { login("membership-rollback-login@example.com", PASSWORD) }
            .isInstanceOf(IllegalStateException::class.java)

        assertThat(count("account_login_sessions")).isEqualTo(1)
        assertThat(session(original.loginSessionId.toString())["revoked_at"]).isNull()
        assertThat(counter(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE)).isEqualTo(1)
        assertThat(counter(AuthRateLimitScope.IP_LOGIN_FAILURE)).isEqualTo(1)
    }

    private fun insertAccount(emailValue: String): Long {
        val passwordHash = passwordPort.hash(AccountPassword.of(PASSWORD)).value
        return accountPort
            .insert(
                AccountInsertCommand(
                    email = Email.of(emailValue),
                    passwordHash = passwordHash,
                    name = null,
                    mobilePhone = null,
                    profileImageUrl = null,
                    emailVerifiedAt = now().minusDays(1),
                    twoFactorEnabled = false,
                    status = AccountStatus.ACTIVE,
                    createdAt = now().minusDays(1),
                ),
            ).id
    }

    private fun login(
        email: String,
        password: String,
    ): LoginResult = loginUseCase.login(LoginCommand(email, LoginPassword.of(password), CLIENT_IP))

    private fun loginError(
        email: String,
        password: String,
    ): AuthenticationErrorCode =
        try {
            login(email, password)
            error("로그인이 실패해야 합니다.")
        } catch (exception: MateException) {
            exception.errorCode as AuthenticationErrorCode
        }

    private fun counter(scope: AuthRateLimitScope): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT attempt_count FROM auth_rate_limit_counters WHERE scope = ?",
                Int::class.java,
                scope.name,
            ),
        )

    private fun session(id: String): Map<String, Any?> =
        jdbcTemplate.queryForMap("SELECT * FROM account_login_sessions WHERE id = ?::uuid", id)

    private fun count(table: String): Int = requireNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $table", Int::class.java))

    private fun countWhere(
        table: String,
        condition: String,
    ): Int = requireNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $table WHERE $condition", Int::class.java))

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    private fun anyLoginPassword(): LoginPassword {
        any<LoginPassword>()
        return LoginPassword.of("Matcher1!")
    }

    private fun anyAccessCommand(): AccessTokenIssueCommand {
        any<AccessTokenIssueCommand>()
        return AccessTokenIssueCommand(
            1L,
            java.util.UUID.randomUUID(),
            now(),
        )
    }

    private companion object {
        const val PASSWORD = "Password1!"
        const val CLIENT_IP = "127.0.0.1"
    }
}
