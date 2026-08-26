package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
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
class GoogleOAuthLoginTransactionConcurrencyIntegrationTest {
    @Autowired
    private lateinit var service: GoogleOAuthLoginTransactionService

    @Autowired
    private lateinit var authorizationPort: OAuthAuthorizationTransactionPort

    @Autowired
    private lateinit var signupPort: SocialSignupTransactionPort

    @Autowired
    private lateinit var accountPort: AccountPort

    @Autowired
    private lateinit var identityPort: SocialIdentityPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    private val executor = Executors.newFixedThreadPool(2)

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE accounts CASCADE")
        jdbc.execute("TRUNCATE TABLE oauth_authorization_transactions")
        jdbc.execute("TRUNCATE TABLE social_signup_transactions")
    }

    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
        executor.awaitTermination(5, TimeUnit.SECONDS)
    }

    @Test
    fun `callback waits for signup completion then rereads identity as existing account`() {
        val now = OffsetDateTime.now().minusSeconds(1)
        insertPendingSignup(SIGNUP_ID, "race-digest", now)
        insertClaimedAuthorization(AUTHORIZATION_ID, now)
        val ticketLocked = CountDownLatch(1)
        val releaseSignup = CountDownLatch(1)

        val signup =
            executor.submit<Long> {
                transaction {
                    val ticket = signupPort.findByTokenDigestForUpdate("race-digest")
                    check(ticket?.status == SocialSignupStatus.PENDING)
                    ticketLocked.countDown()
                    check(releaseSignup.await(5, TimeUnit.SECONDS))
                    val account = insertAccount(now)
                    check(
                        identityPort.insertIfAbsent(
                            SocialIdentityInsertCommand(
                                account.id,
                                SocialAuthProvider.GOOGLE,
                                SUBJECT,
                                now,
                                Email.of("race@example.com"),
                                now,
                            ),
                        ),
                    )
                    check(signupPort.markConsumed(SIGNUP_ID, now.plusSeconds(1)))
                    account.id
                } ?: error("가입 transaction 결과가 없습니다.")
            }
        assertThat(ticketLocked.await(5, TimeUnit.SECONDS)).isTrue()

        val callback =
            executor.submit<GoogleOAuthLoginTransactionOutcome> {
                service.complete(
                    AUTHORIZATION_ID,
                    GoogleOAuthIdentity(SUBJECT, null, null, null),
                    SESSION_ID,
                    refreshToken(SESSION_ID),
                    UNUSED_SIGNUP_ID,
                    "unused-digest",
                )
            }
        assertThat(awaitDatabaseLock()).isTrue()
        releaseSignup.countDown()

        val accountId = signup.get(10, TimeUnit.SECONDS)
        val outcome = callback.get(10, TimeUnit.SECONDS)
        assertThat(outcome).isInstanceOf(GoogleOAuthLoginTransactionOutcome.ExistingAccount::class.java)
        assertThat((outcome as GoogleOAuthLoginTransactionOutcome.ExistingAccount).accountId).isEqualTo(accountId)
        assertThat(signupPort.findByTokenDigest("race-digest")).isNull()
        assertThat(signupPort.findByTokenDigest("unused-digest")).isNull()
    }

    @Test
    fun `failure after replacing stale pending transaction rolls replacement back`() {
        val now = OffsetDateTime.now().minusSeconds(1)
        val account = transaction { insertAccount(now) } ?: error("Account 저장 결과가 없습니다.")
        transaction {
            check(
                identityPort.insertIfAbsent(
                    SocialIdentityInsertCommand(
                        account.id,
                        SocialAuthProvider.GOOGLE,
                        SUBJECT,
                        now,
                        Email.of("race@example.com"),
                        now,
                    ),
                ),
            )
        }
        jdbc.update("UPDATE accounts SET deleted_at = ? WHERE id = ?", now, account.id)
        insertPendingSignup(SIGNUP_ID, "rollback-digest", now)
        insertClaimedAuthorization(AUTHORIZATION_ID, now)

        assertThatThrownBy {
            service.complete(
                AUTHORIZATION_ID,
                GoogleOAuthIdentity(SUBJECT, null, null, null),
                SESSION_ID,
                refreshToken(SESSION_ID),
                UNUSED_SIGNUP_ID,
                "unused-digest",
            )
        }.isInstanceOf(RuntimeException::class.java)

        val pending = signupPort.findByTokenDigest("rollback-digest")
        assertThat(pending?.status).isEqualTo(SocialSignupStatus.PENDING)
        assertThat(pending?.id).isEqualTo(SIGNUP_ID)
    }

    private fun insertPendingSignup(
        id: UUID,
        digest: String,
        now: OffsetDateTime,
    ) {
        val inserted =
            transaction {
                signupPort.insertIfAbsent(
                    SocialSignupTransactionInsertCommand(
                        id,
                        SocialAuthProvider.GOOGLE,
                        SUBJECT,
                        digest,
                        Email.of("verified@example.com"),
                        "가입자",
                        null,
                        "/bids",
                        now,
                        now.plusMinutes(15),
                    ),
                )
            }
        check(inserted != null)
    }

    private fun insertClaimedAuthorization(
        id: UUID,
        now: OffsetDateTime,
    ) {
        transaction {
            authorizationPort.insert(
                OAuthAuthorizationInsertCommand(
                    id,
                    SocialAuthProvider.GOOGLE,
                    "state-$id",
                    "binding-$id",
                    "nonce-$id",
                    "encrypted-pkce",
                    "/bids",
                    now,
                    now.plusMinutes(5),
                ),
            )
            check(authorizationPort.markClaimed(id, now.plusNanos(1)))
        }
    }

    private fun insertAccount(now: OffsetDateTime) =
        accountPort.insert(
            AccountInsertCommand(
                Email.of("snapshot-${UUID.randomUUID()}@example.com"),
                "가입자",
                null,
                null,
                now,
                false,
                AccountStatus.ACTIVE,
                now,
            ),
        )

    private fun refreshToken(sessionId: UUID) = GeneratedRefreshToken(sessionId, "$sessionId.${"R".repeat(43)}", "refresh-$sessionId")

    private fun awaitDatabaseLock(): Boolean {
        repeat(100) {
            val waiting =
                jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock')",
                    Boolean::class.java,
                ) ?: false
            if (waiting) return true
            Thread.sleep(20)
        }
        return false
    }

    private fun <T> transaction(block: () -> T): T? = TransactionTemplate(transactionManager).execute { block() }

    private companion object {
        val SUBJECT: SocialSubject = SocialSubject.of("google-concurrency-subject")
        val SIGNUP_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000001490")
        val UNUSED_SIGNUP_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000001491")
        val AUTHORIZATION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000001492")
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000001493")
    }
}
