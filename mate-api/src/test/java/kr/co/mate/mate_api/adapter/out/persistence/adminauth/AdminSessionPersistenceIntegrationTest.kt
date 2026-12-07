package kr.co.mate.mate_api.adapter.out.persistence.adminauth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminaccount.AdminAccountUseCase
import kr.co.mate.mate_api.application.port.input.adminaccount.UpdateAdminAccountCommand
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.application.port.out.adminauth.AdminSessionPort
import kr.co.mate.mate_api.application.port.out.adminauth.NewAdminSession
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AdminSessionPersistenceIntegrationTest {
    @Autowired private lateinit var port: AdminSessionPort

    @Autowired private lateinit var sessions: AdminSessionUseCase

    @Autowired private lateinit var accounts: AdminAccountUseCase

    @Autowired private lateinit var transactions: TransactionTemplate

    @Autowired private lateinit var jdbc: JdbcTemplate

    private val now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS)

    @BeforeEach
    fun prepare() {
        jdbc.execute(
            "TRUNCATE admin_login_attempts, admin_sessions, admin_account_credentials, admin_account_events, admin_accounts RESTART IDENTITY",
        )
        jdbc.update(
            "INSERT INTO admin_accounts(email, role, status, created_by, created_at, updated_at) VALUES " +
                "('super@example.invalid', 'SUPER_ADMIN', 'ACTIVE', 'internal-api', ?, ?), " +
                "('ops@example.invalid', 'OPERATOR', 'ACTIVE', 'internal-api', ?, ?)",
            now,
            now,
            now,
            now,
        )
    }

    @Test
    fun findUsableSkipsExpiredRevokedAndDisabledSessions() {
        val open = session(2, now.plusHours(1))
        val expired = session(2, now.minusSeconds(1), createdAt = now.minusHours(2))
        val revoked = session(2, now.plusHours(1))
        port.revoke(revoked, now)

        assertThat(port.findUsable(open, now)?.account?.email).isEqualTo("ops@example.invalid")
        assertThat(port.findUsable(expired, now)).isNull()
        assertThat(port.findUsable(revoked, now)).isNull()

        jdbc.update("UPDATE admin_accounts SET status = 'DISABLED' WHERE id = 2")
        assertThat(port.findUsable(open, now)).isNull()
        assertThat(port.findActiveAccountByEmail("ops@example.invalid")).isNull()
    }

    @Test
    fun revokeAllForAccountEndsOnlyThatAccountsOpenSessions() {
        val first = session(2, now.plusHours(1))
        val second = session(2, now.plusHours(1))
        val alreadyRevoked = session(2, now.plusHours(1))
        port.revoke(alreadyRevoked, now.minusMinutes(1))
        val other = session(1, now.plusHours(1))

        transactions.executeWithoutResult { port.revokeAllForAccount(2, now) }

        assertThat(revokedAt(first)).isEqualTo(now.toInstant())
        assertThat(revokedAt(second)).isEqualTo(now.toInstant())
        assertThat(revokedAt(alreadyRevoked)).isEqualTo(now.minusMinutes(1).toInstant())
        assertThat(revokedAt(other)).isNull()
    }

    /** 로그인이 계정을 공유 잠금으로 먼저 읽으면, 사용 중지는 로그인 거래가 끝나기를 기다린 뒤 새 세션까지 끝낸다. */
    @Test
    fun disableWaitsForInFlightLoginAndRevokesItsNewSession() {
        val loginRead = CountDownLatch(1)
        val releaseLogin = CountDownLatch(1)
        val sessionId = UUID.randomUUID()
        Executors.newFixedThreadPool(2).use { executor ->
            val login =
                executor.submit {
                    transactions.executeWithoutResult {
                        val account = requireNotNull(port.findActiveAccountByEmail("ops@example.invalid"))
                        loginRead.countDown()
                        check(releaseLogin.await(10, TimeUnit.SECONDS))
                        port.insert(NewAdminSession(sessionId, account.id, "digest-$sessionId", now, now.plusHours(1)))
                    }
                }
            assertThat(loginRead.await(10, TimeUnit.SECONDS)).isTrue()
            val disable = executor.submit { disable(2) }
            Thread.sleep(500)
            assertThat(disable.isDone).describedAs("사용 중지는 로그인 거래의 공유 잠금을 기다려야 한다").isFalse()

            releaseLogin.countDown()
            login.get(10, TimeUnit.SECONDS)
            disable.get(10, TimeUnit.SECONDS)
        }

        assertThat(revokedAt(sessionId)).isNotNull()
    }

    /** 사용 중지가 먼저 잠그면, 로그인은 기다렸다가 바뀐 상태를 읽고 세션을 만들지 않는다. */
    @Test
    fun loginAfterInFlightDisableIssuesNothing() {
        val disabled = CountDownLatch(1)
        val releaseDisable = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val disable =
                executor.submit {
                    transactions.executeWithoutResult {
                        disable(2)
                        disabled.countDown()
                        check(releaseDisable.await(10, TimeUnit.SECONDS))
                    }
                }
            assertThat(disabled.await(10, TimeUnit.SECONDS)).isTrue()
            val login = executor.submit<Any?> { sessions.issue("ops@example.invalid") }
            Thread.sleep(500)
            assertThat(login.isDone).describedAs("로그인은 사용 중지 거래의 행 잠금을 기다려야 한다").isFalse()

            releaseDisable.countDown()
            disable.get(10, TimeUnit.SECONDS)
            assertThat(login.get(10, TimeUnit.SECONDS)).isNull()
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions", Long::class.java)).isZero()
    }

    private fun disable(accountId: Long) {
        accounts.update(UpdateAdminAccountCommand(accountId, null, AdminAccountStatus.DISABLED, "internal-api"))
    }

    private fun session(
        accountId: Long,
        expiresAt: OffsetDateTime,
        createdAt: OffsetDateTime = now.minusMinutes(5),
    ): UUID {
        val id = UUID.randomUUID()
        port.insert(NewAdminSession(id, accountId, "digest-$id", createdAt, expiresAt))
        return id
    }

    private fun revokedAt(sessionId: UUID) =
        jdbc.queryForObject("SELECT revoked_at FROM admin_sessions WHERE id = ?", OffsetDateTime::class.java, sessionId)?.toInstant()
}
