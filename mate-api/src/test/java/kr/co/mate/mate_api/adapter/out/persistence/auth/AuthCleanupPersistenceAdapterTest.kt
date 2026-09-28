package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.AuthCleanupPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthenticatedAccountCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupFailureReason
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import org.assertj.core.api.Assertions.assertThat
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

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AuthCleanupPersistenceAdapterTest {
    @Autowired
    private lateinit var cleanupPort: AuthCleanupPort

    @Autowired
    private lateinit var oauthPort: OAuthAuthorizationTransactionPort

    @Autowired
    private lateinit var signupPort: SocialSignupTransactionPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE account_login_sessions, oauth_authorization_transactions, social_signup_transactions")
    }

    @Test
    fun `bounded cleanup makes expired records terminal before retention deletes them`() {
        transaction { oauthPort.insert(oauthCommand(OAUTH_PENDING_ONE, "state-one", NOW.minusMinutes(20), NOW.minusMinutes(10))) }
        transaction { oauthPort.insert(oauthCommand(OAUTH_PENDING_TWO, "state-two", NOW.minusMinutes(20), NOW.minusMinutes(10))) }
        transaction {
            oauthPort.insert(oauthCommand(OAUTH_CLAIMED, "state-claimed", NOW.minusMinutes(20), NOW.minusMinutes(10)))
            oauthPort.markClaimed(OAUTH_CLAIMED, NOW.minusMinutes(15))
        }
        transaction {
            oauthPort.insert(oauthCommand(OAUTH_RETAINED, "state-retained", NOW.minusDays(10), NOW.minusDays(9)))
            oauthPort.markClaimed(OAUTH_RETAINED, NOW.minusDays(10).plusMinutes(1))
            oauthPort.markCompleted(OAUTH_RETAINED, NOW.minusDays(9))
        }
        transaction {
            signupPort.insertIfAbsent(
                signupCommand(SIGNUP_EXPIRED, "signup-expired", NOW.minusMinutes(20), NOW.minusMinutes(5)),
            )
        }
        transaction {
            signupPort.insertIfAbsent(signupCommand(SIGNUP_RETAINED, "signup-retained", NOW.minusDays(10), NOW.minusDays(9)))
            signupPort.markConsumed(SIGNUP_RETAINED, NOW.minusDays(9))
        }

        assertThat(transaction { cleanupPort.deleteExpiredPendingOAuth(COMMAND) }).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM oauth_authorization_transactions WHERE status = 'PENDING'", Int::class.java))
            .isEqualTo(1)
        assertThat(transaction { cleanupPort.deleteExpiredPendingOAuth(COMMAND) }).isEqualTo(1)
        assertThat(transaction { cleanupPort.failExpiredClaimedOAuth(COMMAND) }).isEqualTo(1)
        assertThat(transaction { cleanupPort.deleteRetainedOAuth(COMMAND) }).isEqualTo(1)
        assertThat(transaction { cleanupPort.failExpiredSocialSignups(COMMAND) }).isEqualTo(1)

        val expiredSignup = signupPort.findById(SIGNUP_EXPIRED)
        assertThat(expiredSignup?.tokenDigest).isNull()
        val failedRow =
            jdbc.queryForMap(
                "SELECT status, failure_reason, token_digest FROM social_signup_transactions WHERE id = ?",
                SIGNUP_EXPIRED,
            )
        assertThat(failedRow["status"]).isEqualTo("FAILED")
        assertThat(failedRow["failure_reason"]).isEqualTo(SocialSignupFailureReason.TICKET_EXPIRED.name)
        assertThat(failedRow["token_digest"]).isNull()

        assertThat(transaction { cleanupPort.deleteRetainedSocialSignups(COMMAND) }).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM oauth_authorization_transactions", Int::class.java)).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM social_signup_transactions", Int::class.java)).isEqualTo(1)
    }

    @Test
    fun `session cleanup revokes absolute expiry and retains replacement referenced history`() {
        val accountId = insertAccount()
        insertActiveSession(EXPIRED_SESSION, accountId, NOW.minusDays(8), NOW.minusMinutes(1))
        insertRevokedSession(REFERENCED_SESSION, accountId, NOW.minusDays(500), "USER_LOGOUT", null)
        insertRevokedSession(REFERENCE_HOLDER_SESSION, accountId, NOW.minusDays(1), "REPLACED_BY_NEW_LOGIN", REFERENCED_SESSION)
        insertRevokedSession(DELETABLE_SESSION, accountId, NOW.minusDays(498), "USER_LOGOUT", null)

        assertThat(transaction { cleanupPort.revokeExpiredSessions(SESSION_COMMAND) }).isEqualTo(1)
        assertThat(
            jdbc.queryForMap(
                "SELECT refresh_token_digest, revoke_reason, replaced_by_session_id FROM account_login_sessions WHERE id = ?",
                EXPIRED_SESSION,
            ),
        ).containsEntry("refresh_token_digest", null)
            .containsEntry("revoke_reason", "REFRESH_TOKEN_EXPIRED")
            .containsEntry("replaced_by_session_id", null)
        assertThat(transaction { cleanupPort.revokeExpiredSessions(SESSION_COMMAND) }).isZero()

        assertThat(transaction { cleanupPort.deleteRetainedSessions(SESSION_COMMAND) }).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_login_sessions WHERE id = ?", Int::class.java, REFERENCED_SESSION))
            .isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_login_sessions WHERE id = ?", Int::class.java, DELETABLE_SESSION))
            .isZero()
    }

    @Test
    fun `retention preserves ready completion until consumed or expired`() {
        val command = AuthCleanupBatchCommand(NOW, NOW, NOW, NOW, 10)
        transaction {
            oauthPort.insert(oauthCommand(OAUTH_RETAINED, "ready", NOW.minusMinutes(2), NOW.plusMinutes(3)))
            check(oauthPort.markClaimed(OAUTH_RETAINED, NOW.minusMinutes(1)))
            check(
                oauthPort.markAuthenticated(OAuthAuthenticatedAccountCommand(OAUTH_RETAINED, 7L, NOW.minusSeconds(50), NOW.plusMinutes(4))),
            )
        }
        assertThat(transaction { cleanupPort.deleteRetainedOAuth(command) }).isZero()
        transaction { check(oauthPort.consumeSessionCompletion(OAUTH_RETAINED, NOW)) }
        assertThat(transaction { cleanupPort.deleteRetainedOAuth(command) }).isEqualTo(1)

        transaction {
            oauthPort.insert(oauthCommand(OAUTH_RETAINED, "expired-ready", NOW.minusMinutes(10), NOW.minusMinutes(5)))
            check(oauthPort.markClaimed(OAUTH_RETAINED, NOW.minusMinutes(9)))
            check(oauthPort.markAuthenticated(OAuthAuthenticatedAccountCommand(OAUTH_RETAINED, 7L, NOW.minusMinutes(8), NOW)))
        }
        assertThat(transaction { cleanupPort.deleteRetainedOAuth(command) }).isEqualTo(1)
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "cleanup-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertActiveSession(
        id: UUID,
        accountId: Long,
        createdAt: OffsetDateTime,
        expiresAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO account_login_sessions
                (id, account_id, client_type, refresh_token_digest, refresh_expires_at,
                 last_refreshed_at, created_at, updated_at)
            VALUES (?, ?, 'WEB', ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            accountId,
            "digest-$id",
            expiresAt,
            createdAt.plusMinutes(1),
            createdAt,
            createdAt,
        )
    }

    private fun insertRevokedSession(
        id: UUID,
        accountId: Long,
        revokedAt: OffsetDateTime,
        reason: String,
        replacedBy: UUID?,
    ) {
        jdbc.update(
            """
            INSERT INTO account_login_sessions
                (id, account_id, client_type, refresh_token_digest, refresh_expires_at,
                 last_refreshed_at, revoked_at, revoke_reason, replaced_by_session_id, created_at, updated_at)
            VALUES (?, ?, 'WEB', NULL, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            accountId,
            revokedAt.plusDays(1),
            revokedAt.minusMinutes(1),
            revokedAt,
            reason,
            replacedBy,
            revokedAt.minusDays(1),
            revokedAt,
        )
    }

    private fun oauthCommand(
        id: UUID,
        state: String,
        issuedAt: OffsetDateTime,
        expiresAt: OffsetDateTime,
    ) = OAuthAuthorizationInsertCommand(
        id,
        SocialAuthProvider.GOOGLE,
        state,
        "browser-$state",
        "nonce-$state",
        "encrypted-$state",
        "/bids",
        "https://mate.example",
        issuedAt,
        expiresAt,
    )

    private fun signupCommand(
        id: UUID,
        digest: String,
        issuedAt: OffsetDateTime,
        expiresAt: OffsetDateTime,
    ) = SocialSignupTransactionInsertCommand(
        id,
        SocialAuthProvider.GOOGLE,
        SocialSubject.of("subject-$id"),
        digest,
        Email.of("verified-$id@example.com"),
        "가입자",
        null,
        "/bids",
        "https://local.mate-bid.com:3000",
        issuedAt,
        expiresAt,
    )

    private fun <T> transaction(block: () -> T): T? = TransactionTemplate(transactionManager).execute { block() }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        val COMMAND = AuthCleanupBatchCommand(NOW, NOW.minusDays(7), NOW.minusDays(7), NOW.minusDays(365), 1)
        val OAUTH_PENDING_ONE: UUID = UUID.fromString("00000000-0000-0000-0000-000000000181")
        val OAUTH_PENDING_TWO: UUID = UUID.fromString("00000000-0000-0000-0000-000000000182")
        val OAUTH_CLAIMED: UUID = UUID.fromString("00000000-0000-0000-0000-000000000183")
        val OAUTH_RETAINED: UUID = UUID.fromString("00000000-0000-0000-0000-000000000184")
        val SIGNUP_EXPIRED: UUID = UUID.fromString("00000000-0000-0000-0000-000000000185")
        val SIGNUP_RETAINED: UUID = UUID.fromString("00000000-0000-0000-0000-000000000186")
        val EXPIRED_SESSION: UUID = UUID.fromString("00000000-0000-0000-0000-000000000187")
        val REFERENCED_SESSION: UUID = UUID.fromString("00000000-0000-0000-0000-000000000188")
        val REFERENCE_HOLDER_SESSION: UUID = UUID.fromString("00000000-0000-0000-0000-000000000189")
        val DELETABLE_SESSION: UUID = UUID.fromString("00000000-0000-0000-0000-000000000190")
        val SESSION_COMMAND = AuthCleanupBatchCommand(NOW, NOW.minusDays(7), NOW.minusDays(7), NOW.minusDays(365), 10)
    }
}
