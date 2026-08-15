package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.LoginCommand
import kr.co.mate.mate_api.application.port.input.auth.LoginUseCase
import kr.co.mate.mate_api.application.port.input.auth.LogoutCommand
import kr.co.mate.mate_api.application.port.input.auth.LogoutUseCase
import kr.co.mate.mate_api.application.port.input.auth.RefreshCommand
import kr.co.mate.mate_api.application.port.input.auth.RefreshResult
import kr.co.mate.mate_api.application.port.input.auth.RefreshUseCase
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.PasswordCredentialPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.vo.AccountPassword
import kr.co.mate.mate_api.domain.auth.vo.LoginPassword
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.reset
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import java.time.Clock
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BrowserSessionFlowIntegrationTest {
    @Autowired
    private lateinit var accessAuthenticationUseCase: AccessAuthenticationUseCase

    @Autowired
    private lateinit var loginUseCase: LoginUseCase

    @Autowired
    private lateinit var refreshUseCase: RefreshUseCase

    @Autowired
    private lateinit var logoutUseCase: LogoutUseCase

    @MockitoSpyBean
    private lateinit var accountPort: AccountPort

    @Autowired
    private lateinit var passwordPort: PasswordCredentialPort

    @Autowired
    private lateinit var secrets: AuthenticationSecretPort

    @MockitoSpyBean
    private lateinit var issuer: AccessTokenIssuerPort

    @MockitoSpyBean
    private lateinit var memberships: CompanyMembershipPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var clock: Clock

    @BeforeEach
    fun setUp() {
        reset(accountPort, issuer, memberships)
        jdbcTemplate.execute(
            "TRUNCATE TABLE account_login_sessions, auth_rate_limit_counters, company_memberships, accounts RESTART IDENTITY CASCADE",
        )
    }

    @AfterEach
    fun tearDown() {
        reset(accountPort, issuer, memberships)
    }

    @Test
    fun `refresh rotates digest in same session without extending absolute expiry`() {
        insertAccount("refresh-success@example.com")
        val login = login("refresh-success@example.com")
        val before = session(login.loginSessionId)

        val refreshed = refreshUseCase.refresh(RefreshCommand(login.refreshToken.value))
        val after = session(login.loginSessionId)

        assertThat(refreshed.loginSessionId).isEqualTo(login.loginSessionId)
        assertThat(refreshed.refreshExpiresAt).isCloseTo(login.refreshExpiresAt, within(1, ChronoUnit.MICROS))
        assertThat(refreshed.refreshToken.value).isNotEqualTo(login.refreshToken.value)
        assertThat(after["refresh_token_digest"]).isNotEqualTo(before["refresh_token_digest"])
        assertThat(after["refresh_expires_at"]).isEqualTo(before["refresh_expires_at"])
        assertThat(after.values).doesNotContain(login.refreshToken.value, refreshed.refreshToken.value)
        assertThat(refreshed.toString()).doesNotContain(refreshed.accessToken.value, refreshed.refreshToken.value)
    }

    @Test
    fun `new login replaces old session so only the new access token authenticates`() {
        val accountId = insertAccount("access-replacement@example.com")
        val first = login("access-replacement@example.com")
        assertThat(
            accessAuthenticationUseCase.authenticate(AccessAuthenticationCommand(first.accessToken.value)).accountId,
        ).isEqualTo(accountId)

        val second = login("access-replacement@example.com")

        assertThat(second.loginSessionId).isNotEqualTo(first.loginSessionId)
        assertError(AuthenticationErrorCode.SESSION_REPLACED) {
            accessAuthenticationUseCase.authenticate(AccessAuthenticationCommand(first.accessToken.value))
        }
        val current = accessAuthenticationUseCase.authenticate(AccessAuthenticationCommand(second.accessToken.value))
        assertThat(current.accountId).isEqualTo(accountId)
        assertThat(current.loginSessionId).isEqualTo(second.loginSessionId)
        assertThat(session(first.loginSessionId)["revoke_reason"]).isEqualTo("REPLACED_BY_NEW_LOGIN")
    }

    @Test
    fun `active refresh digest mismatch commits mismatch revocation before unauthorized response`() {
        insertAccount("refresh-mismatch@example.com")
        val login = login("refresh-mismatch@example.com")
        val forged = secrets.generateRefreshToken(login.loginSessionId)

        assertError(AuthenticationErrorCode.SESSION_INVALID) {
            refreshUseCase.refresh(RefreshCommand(forged.value))
        }

        val stored = session(login.loginSessionId)
        assertThat(stored["refresh_token_digest"]).isNull()
        assertThat(stored["revoke_reason"]).isEqualTo("REFRESH_TOKEN_MISMATCH")
        assertThat(stored["revoked_at"]).isNotNull()
    }

    @Test
    fun `absolute expired active session commits expired revocation before unauthorized response`() {
        insertAccount("refresh-expired@example.com")
        val login = login("refresh-expired@example.com")
        val historicalCreatedAt = OffsetDateTime.now(clock).minusDays(8)
        jdbcTemplate.update(
            """
            UPDATE account_login_sessions
            SET created_at = ?, last_refreshed_at = ?, refresh_expires_at = ?, updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            historicalCreatedAt,
            historicalCreatedAt,
            OffsetDateTime.now(clock).minusSeconds(1),
            historicalCreatedAt,
            login.loginSessionId,
        )

        assertError(AuthenticationErrorCode.SESSION_INVALID) {
            refreshUseCase.refresh(RefreshCommand(login.refreshToken.value))
        }

        val stored = session(login.loginSessionId)
        assertThat(stored["refresh_token_digest"]).isNull()
        assertThat(stored["revoke_reason"]).isEqualTo("REFRESH_TOKEN_EXPIRED")
    }

    @Test
    fun `inactive or deleted account leaves session unchanged and returns account not active`() {
        listOf("SUSPENDED", "DELETED").forEachIndexed { index, state ->
            val email = "refresh-account-state-$index@example.com"
            val accountId = insertAccount(email)
            val login = login(email)
            val before = session(login.loginSessionId)
            if (state == "SUSPENDED") {
                jdbcTemplate.update("UPDATE accounts SET status = 'SUSPENDED', updated_at = CURRENT_TIMESTAMP WHERE id = ?", accountId)
            } else {
                jdbcTemplate
                    .update(
                        "UPDATE accounts SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                        accountId,
                    )
            }

            assertError(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE) {
                refreshUseCase.refresh(RefreshCommand(login.refreshToken.value))
            }

            val after = session(login.loginSessionId)
            assertThat(after["refresh_token_digest"]).isEqualTo(before["refresh_token_digest"])
            assertThat(after["revoked_at"]).isNull()
        }
    }

    @Test
    fun `forged logout cookie is idempotent and cannot revoke active session`() {
        insertAccount("logout-mismatch@example.com")
        val login = login("logout-mismatch@example.com")
        val forged = secrets.generateRefreshToken(login.loginSessionId)

        logoutUseCase.logout(LogoutCommand(forged.value))

        assertThat(session(login.loginSessionId)["revoked_at"]).isNull()
        assertThat(refreshUseCase.refresh(RefreshCommand(login.refreshToken.value)).loginSessionId)
            .isEqualTo(login.loginSessionId)
    }

    @Test
    fun `matching logout cookie revokes session and repeated logout stays idempotent`() {
        insertAccount("logout-success@example.com")
        val login = login("logout-success@example.com")

        logoutUseCase.logout(LogoutCommand(login.refreshToken.value))
        logoutUseCase.logout(LogoutCommand(login.refreshToken.value))

        val stored = session(login.loginSessionId)
        assertThat(stored["refresh_token_digest"]).isNull()
        assertThat(stored["revoke_reason"]).isEqualTo("USER_LOGOUT")
        assertError(AuthenticationErrorCode.SESSION_INVALID) {
            refreshUseCase.refresh(RefreshCommand(login.refreshToken.value))
        }
    }

    @Test
    fun `JWT issue failure rolls back refresh digest rotation`() {
        insertAccount("refresh-rollback@example.com")
        val login = login("refresh-rollback@example.com")
        val before = session(login.loginSessionId)
        val target = AopTestUtils.getUltimateTargetObject<AccessTokenIssuerPort>(issuer)
        doThrow(IllegalStateException("JWT issue failed")).`when`(target).issue(anyAccessIssue())

        assertThatThrownBy { refreshUseCase.refresh(RefreshCommand(login.refreshToken.value)) }
            .isInstanceOf(IllegalStateException::class.java)

        val after = session(login.loginSessionId)
        assertThat(after["refresh_token_digest"]).isEqualTo(before["refresh_token_digest"])
        assertThat(after["last_refreshed_at"]).isEqualTo(before["last_refreshed_at"])
        assertThat(after["revoked_at"]).isNull()
    }

    @Test
    fun `membership failure rolls back refresh digest rotation`() {
        insertAccount("refresh-membership-rollback@example.com")
        val login = login("refresh-membership-rollback@example.com")
        val before = session(login.loginSessionId)
        val target = AopTestUtils.getUltimateTargetObject<CompanyMembershipPort>(memberships)
        doThrow(IllegalStateException("membership read failed")).`when`(target).findActiveByAccountId(login.accountId)

        assertThatThrownBy { refreshUseCase.refresh(RefreshCommand(login.refreshToken.value)) }
            .isInstanceOf(IllegalStateException::class.java)

        val after = session(login.loginSessionId)
        assertThat(after["refresh_token_digest"]).isEqualTo(before["refresh_token_digest"])
        assertThat(after["last_refreshed_at"]).isEqualTo(before["last_refreshed_at"])
        assertThat(after["revoked_at"]).isNull()
    }

    @Test
    fun `same cookie concurrent refresh deterministically lets first rotate then second revoke mismatch`() {
        val accountId = insertAccount("concurrent-refresh@example.com")
        val login = login("concurrent-refresh@example.com")
        val locks = orderAccountLocks(accountId, FIRST_REFRESH_THREAD, SECOND_REFRESH_THREAD)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first =
                executor.submit<RefreshResult> {
                    Thread.currentThread().name = FIRST_REFRESH_THREAD
                    refreshUseCase.refresh(RefreshCommand(login.refreshToken.value))
                }
            assertThat(locks.firstLocked.await(5, TimeUnit.SECONDS)).isTrue()
            val second =
                executor.submit<AuthenticationErrorCode> {
                    Thread.currentThread().name = SECOND_REFRESH_THREAD
                    refreshError(login.refreshToken.value)
                }
            assertThat(locks.secondAttempted.await(5, TimeUnit.SECONDS)).isTrue()
            locks.releaseFirst.countDown()

            val firstResult = first.get(15, TimeUnit.SECONDS)
            assertThat(second.get(15, TimeUnit.SECONDS)).isEqualTo(AuthenticationErrorCode.SESSION_INVALID)
            val stored = session(login.loginSessionId)
            assertThat(stored["refresh_token_digest"]).isNull()
            assertThat(stored["revoke_reason"]).isEqualTo("REFRESH_TOKEN_MISMATCH")
            assertThat(refreshError(firstResult.refreshToken.value)).isEqualTo(AuthenticationErrorCode.SESSION_INVALID)
        } finally {
            locks.releaseFirst.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun `logout commit before refresh makes refresh invalid without deadlock`() {
        val accountId = insertAccount("logout-first@example.com")
        val login = login("logout-first@example.com")
        val locks = orderAccountLocks(accountId, LOGOUT_FIRST_THREAD, REFRESH_SECOND_THREAD)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val logout =
                executor.submit<Unit> {
                    Thread.currentThread().name = LOGOUT_FIRST_THREAD
                    logoutUseCase.logout(LogoutCommand(login.refreshToken.value))
                }
            assertThat(locks.firstLocked.await(5, TimeUnit.SECONDS)).isTrue()
            val refresh =
                executor.submit<AuthenticationErrorCode> {
                    Thread.currentThread().name = REFRESH_SECOND_THREAD
                    refreshError(login.refreshToken.value)
                }
            assertThat(locks.secondAttempted.await(5, TimeUnit.SECONDS)).isTrue()
            locks.releaseFirst.countDown()

            logout.get(15, TimeUnit.SECONDS)
            assertThat(refresh.get(15, TimeUnit.SECONDS)).isEqualTo(AuthenticationErrorCode.SESSION_INVALID)
            assertThat(session(login.loginSessionId)["revoke_reason"]).isEqualTo("USER_LOGOUT")
        } finally {
            locks.releaseFirst.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun `refresh commit before logout keeps rotated session active without deadlock`() {
        val accountId = insertAccount("refresh-first@example.com")
        val login = login("refresh-first@example.com")
        val locks = orderAccountLocks(accountId, REFRESH_FIRST_THREAD, LOGOUT_SECOND_THREAD)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val refresh =
                executor.submit<RefreshResult> {
                    Thread.currentThread().name = REFRESH_FIRST_THREAD
                    refreshUseCase.refresh(RefreshCommand(login.refreshToken.value))
                }
            assertThat(locks.firstLocked.await(5, TimeUnit.SECONDS)).isTrue()
            val logout =
                executor.submit {
                    Thread.currentThread().name = LOGOUT_SECOND_THREAD
                    logoutUseCase.logout(LogoutCommand(login.refreshToken.value))
                }
            assertThat(locks.secondAttempted.await(5, TimeUnit.SECONDS)).isTrue()
            locks.releaseFirst.countDown()

            val refreshed = refresh.get(15, TimeUnit.SECONDS)
            logout.get(15, TimeUnit.SECONDS)
            assertThat(session(login.loginSessionId)["revoked_at"]).isNull()
            assertThat(refreshUseCase.refresh(RefreshCommand(refreshed.refreshToken.value)).loginSessionId)
                .isEqualTo(login.loginSessionId)
        } finally {
            locks.releaseFirst.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    private fun insertAccount(emailValue: String): Long {
        val now = OffsetDateTime.now(clock).minusDays(1)
        return accountPort
            .insert(
                AccountInsertCommand(
                    email = Email.of(emailValue),
                    passwordHash = passwordPort.hash(AccountPassword.of(PASSWORD)).value,
                    name = null,
                    mobilePhone = null,
                    profileImageUrl = null,
                    emailVerifiedAt = now,
                    twoFactorEnabled = false,
                    status = AccountStatus.ACTIVE,
                    createdAt = now,
                ),
            ).id
    }

    private fun login(email: String) =
        loginUseCase.login(
            LoginCommand(
                email = email,
                password = LoginPassword.of(PASSWORD),
                clientIp = "127.0.0.91",
            ),
        )

    private fun session(sessionId: UUID): Map<String, Any?> =
        requireNotNull(
            jdbcTemplate.queryForMap("SELECT * FROM account_login_sessions WHERE id = ?", sessionId),
        )

    private fun assertError(
        expected: AuthenticationErrorCode,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(expected) }
    }

    private fun refreshError(refreshToken: String): AuthenticationErrorCode =
        try {
            refreshUseCase.refresh(RefreshCommand(refreshToken))
            error("Refresh가 성공했습니다.")
        } catch (exception: MateException) {
            exception.errorCode as AuthenticationErrorCode
        }

    /** 첫 요청의 Account 잠금 뒤 두 번째 요청이 같은 잠금을 시도한 것을 확인하고 commit 순서를 제어한다. */
    private fun orderAccountLocks(
        accountId: Long,
        firstThread: String,
        secondThread: String,
    ): AccountLockOrder {
        val order = AccountLockOrder()
        val target = AopTestUtils.getUltimateTargetObject<AccountPort>(accountPort)
        doAnswer { invocation ->
            when (Thread.currentThread().name) {
                firstThread -> {
                    val account = invocation.callRealMethod()
                    order.firstLocked.countDown()
                    check(order.releaseFirst.await(10, TimeUnit.SECONDS)) { "첫 요청의 Account 잠금 해제 신호를 받지 못했습니다." }
                    account
                }
                secondThread -> {
                    order.secondAttempted.countDown()
                    invocation.callRealMethod()
                }
                else -> invocation.callRealMethod()
            }
        }.`when`(target).findByIdForUpdate(accountId)
        return order
    }

    private fun anyAccessIssue(): AccessTokenIssueCommand {
        any<AccessTokenIssueCommand>()
        return AccessTokenIssueCommand(1L, UUID.randomUUID(), OffsetDateTime.now(clock))
    }

    private companion object {
        const val PASSWORD = "Password1!"
        const val FIRST_REFRESH_THREAD = "refresh-same-cookie-first"
        const val SECOND_REFRESH_THREAD = "refresh-same-cookie-second"
        const val LOGOUT_FIRST_THREAD = "logout-race-first"
        const val REFRESH_SECOND_THREAD = "refresh-race-second"
        const val REFRESH_FIRST_THREAD = "refresh-race-first"
        const val LOGOUT_SECOND_THREAD = "logout-race-second"
    }
}

/** 동시 요청의 Account 잠금 획득·시도·해제 순서를 테스트에서 결정적으로 제어한다. */
private class AccountLockOrder(
    val firstLocked: CountDownLatch = CountDownLatch(1),
    val secondAttempted: CountDownLatch = CountDownLatch(1),
    val releaseFirst: CountDownLatch = CountDownLatch(1),
)
