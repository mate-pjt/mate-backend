package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AccountLoginSessionPersistenceAdapterTest {
    @Autowired
    private lateinit var port: AccountLoginSessionPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE account_login_sessions, accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `session saves queries and locks`() {
        val accountId = insertAccount("session@example.com")
        val command = activeCommand(accountId, "first")
        val inserted = port.insert(command)

        assertThat(port.findById(command.id)).isEqualTo(inserted)
        TransactionTemplate(transactionManager).executeWithoutResult {
            assertThat(port.findByIdForUpdate(command.id)).isEqualTo(inserted)
            assertThat(port.findUnrevokedByAccountAndClientForUpdate(accountId, AuthClientType.WEB)).isEqualTo(inserted)
        }
    }

    @Test
    fun `concurrent active WEB session inserts allow exactly one`() {
        val accountId = insertAccount("concurrent-session@example.com")
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                listOf("first", "second").map { digest ->
                    executor.submit<Any> {
                        ready.countDown()
                        check(start.await(10, TimeUnit.SECONDS))
                        runCatching { port.insert(activeCommand(accountId, digest)) }.fold({ it }, { it })
                    }
                }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            val results = futures.map { it.get(20, TimeUnit.SECONDS) }

            assertThat(results.count { it is kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord })
                .isOne()
            assertThat(results.count { it is DataIntegrityViolationException }).isOne()
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun `revoked session allows new active WEB session`() {
        val accountId = insertAccount("relogin@example.com")
        val first = port.insert(activeCommand(accountId, "first"))
        assertThat(
            port.update(
                AccountLoginSessionUpdateCommand(
                    id = first.id,
                    refreshTokenDigest = null,
                    lastRefreshedAt = first.lastRefreshedAt,
                    revokedAt = NOW.plusMinutes(1),
                    revokeReason = AccountLoginSessionRevokeReason.USER_LOGOUT,
                    replacedBySessionId = null,
                    updatedAt = NOW.plusMinutes(1),
                ),
            ),
        ).isTrue()

        assertThat(port.insert(activeCommand(accountId, "second")).refreshTokenDigest).isEqualTo("second")
    }

    @Test
    fun `deferred self reference permits replacement transaction and rejects missing target at commit`() {
        val accountId = insertAccount("replacement@example.com")
        val first = port.insert(activeCommand(accountId, "first"))
        val replacementId = UUID.randomUUID()

        TransactionTemplate(transactionManager).executeWithoutResult {
            check(
                port.update(
                    AccountLoginSessionUpdateCommand(
                        id = first.id,
                        refreshTokenDigest = null,
                        lastRefreshedAt = first.lastRefreshedAt,
                        revokedAt = NOW.plusMinutes(1),
                        revokeReason = AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN,
                        replacedBySessionId = replacementId,
                        updatedAt = NOW.plusMinutes(1),
                    ),
                ),
            )
            port.insert(activeCommand(accountId, "replacement", replacementId))
        }

        assertThat(port.findById(first.id)?.replacedBySessionId).isEqualTo(replacementId)
        assertThat(port.findById(replacementId)?.refreshTokenDigest).isEqualTo("replacement")

        val orphanAccountId = insertAccount("orphan-replacement@example.com")
        val orphan = port.insert(activeCommand(orphanAccountId, "orphan"))
        assertThatThrownBy {
            TransactionTemplate(transactionManager).executeWithoutResult {
                port.update(
                    AccountLoginSessionUpdateCommand(
                        id = orphan.id,
                        refreshTokenDigest = null,
                        lastRefreshedAt = orphan.lastRefreshedAt,
                        revokedAt = NOW.plusMinutes(1),
                        revokeReason = AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN,
                        replacedBySessionId = UUID.randomUUID(),
                        updatedAt = NOW.plusMinutes(1),
                    ),
                )
            }
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun activeCommand(
        accountId: Long,
        digest: String,
        id: UUID = UUID.randomUUID(),
    ) = AccountLoginSessionInsertCommand(
        id = id,
        accountId = accountId,
        clientType = AuthClientType.WEB,
        refreshTokenDigest = digest,
        refreshExpiresAt = NOW.plusDays(7),
        lastRefreshedAt = NOW,
        revokedAt = null,
        revokeReason = null,
        replacedBySessionId = null,
        createdAt = NOW,
    )

    private fun insertAccount(email: String): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'hash', 'ACTIVE') RETURNING id",
            Long::class.java,
            email,
        ) ?: error("Account를 저장할 수 없습니다.")

    companion object {
        private val NOW = OffsetDateTime.parse("2026-08-09T10:00:00+09:00")
    }
}
