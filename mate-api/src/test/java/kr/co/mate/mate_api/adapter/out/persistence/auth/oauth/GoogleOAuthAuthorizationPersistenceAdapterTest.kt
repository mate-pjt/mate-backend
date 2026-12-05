package kr.co.mate.mate_api.adapter.out.persistence.auth.oauth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthenticatedAccountCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationPurpose
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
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
class GoogleOAuthAuthorizationPersistenceAdapterTest {
    @Autowired
    private lateinit var port: OAuthAuthorizationTransactionPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE oauth_authorization_transactions RESTART IDENTITY CASCADE")
    }

    @Test
    fun `claim removes encrypted verifier and terminal transition is one time`() {
        val inserted = port.insert(command())
        assertThat(inserted.status).isEqualTo(OAuthAuthorizationStatus.PENDING)
        assertThat(inserted.toString()).doesNotContain("encrypted-verifier")

        TransactionTemplate(transactionManager).executeWithoutResult {
            val locked = port.findByStateDigestForUpdate("state-digest")
            assertThat(locked?.encryptedPkceVerifier).isEqualTo("encrypted-verifier")
            assertThat(port.markClaimed(TRANSACTION_ID, NOW.plusSeconds(1))).isTrue()
        }

        TransactionTemplate(transactionManager).executeWithoutResult {
            val locked = port.findByIdForUpdate(TRANSACTION_ID)
            assertThat(locked?.status).isEqualTo(OAuthAuthorizationStatus.CLAIMED)
            assertThat(locked?.encryptedPkceVerifier).isNull()
            assertThat(port.markCompleted(TRANSACTION_ID, NOW.plusSeconds(2))).isTrue()
        }

        assertThat(port.markCompleted(TRANSACTION_ID, NOW.plusSeconds(3))).isFalse()
        assertThat(port.markFailed(TRANSACTION_ID, NOW.plusSeconds(3))).isFalse()
    }

    @Test
    fun `authenticated result persists once and completion consumption respects expiry boundary`() {
        port.insert(command())
        val authenticated = OAuthAuthenticatedAccountCommand(TRANSACTION_ID, 7L, NOW.plusSeconds(2), NOW.plusMinutes(5))
        assertThat(port.markAuthenticated(authenticated)).isFalse()
        assertThat(port.markClaimed(TRANSACTION_ID, NOW.plusSeconds(1))).isTrue()
        assertThat(port.markAuthenticated(authenticated)).isTrue()
        assertThat(port.markAuthenticated(authenticated)).isFalse()
        TransactionTemplate(transactionManager).executeWithoutResult {
            val stored = requireNotNull(port.findByIdForUpdate(TRANSACTION_ID))
            assertThat(stored.authenticatedAccountId).isEqualTo(7L)
            assertThat(stored.sessionCompletionExpiresAt).isEqualTo(NOW.plusMinutes(5))
            assertThat(stored.sessionCompletedAt).isNull()
            assertThat(stored.encryptedPkceVerifier).isNull()
            assertThat(port.consumeSessionCompletion(TRANSACTION_ID, NOW.plusMinutes(5))).isFalse()
            assertThat(port.consumeSessionCompletion(TRANSACTION_ID, NOW.plusMinutes(4))).isTrue()
            assertThat(port.consumeSessionCompletion(TRANSACTION_ID, NOW.plusMinutes(4))).isFalse()
        }
    }

    @Test
    fun `login purpose is stored and read back, defaulting to user login`() {
        assertThat(port.insert(command()).purpose).isEqualTo(OAuthAuthorizationPurpose.USER_LOGIN)
        jdbcTemplate.execute("TRUNCATE TABLE oauth_authorization_transactions RESTART IDENTITY CASCADE")

        val inserted = port.insert(command(OAuthAuthorizationPurpose.ADMIN_LOGIN))

        assertThat(inserted.purpose).isEqualTo(OAuthAuthorizationPurpose.ADMIN_LOGIN)
        TransactionTemplate(transactionManager).executeWithoutResult {
            assertThat(port.findByStateDigestForUpdate("state-digest")?.purpose).isEqualTo(OAuthAuthorizationPurpose.ADMIN_LOGIN)
        }
        assertThat(jdbcTemplate.queryForObject("SELECT purpose FROM oauth_authorization_transactions", String::class.java))
            .isEqualTo("ADMIN_LOGIN")
    }

    private fun command(purpose: OAuthAuthorizationPurpose = OAuthAuthorizationPurpose.USER_LOGIN) =
        OAuthAuthorizationInsertCommand(
            id = TRANSACTION_ID,
            provider = SocialAuthProvider.GOOGLE,
            stateDigest = "state-digest",
            browserBindingDigest = "browser-digest",
            nonceDigest = "nonce-digest",
            encryptedPkceVerifier = "encrypted-verifier",
            returnTo = "/bids?tab=overview",
            returnOrigin = "https://mate.example",
            issuedAt = NOW,
            expiresAt = NOW.plusMinutes(5),
            purpose = purpose,
        )

    private companion object {
        val TRANSACTION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}
