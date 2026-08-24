package kr.co.mate.mate_api.adapter.out.persistence.auth.oauth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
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

    private fun command() =
        OAuthAuthorizationInsertCommand(
            id = TRANSACTION_ID,
            provider = SocialAuthProvider.GOOGLE,
            stateDigest = "state-digest",
            browserBindingDigest = "browser-digest",
            nonceDigest = "nonce-digest",
            encryptedPkceVerifier = "encrypted-verifier",
            returnTo = "/bids?tab=overview",
            issuedAt = NOW,
            expiresAt = NOW.plusMinutes(5),
        )

    private companion object {
        val TRANSACTION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}
