package kr.co.mate.mate_api.adapter.out.persistence.auth.oauth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityAuthenticationCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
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
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class SocialIdentityPersistenceAdapterTest {
    @Autowired
    private lateinit var port: SocialIdentityPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE account_social_identities, account_login_sessions, accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `provider subject lookup ignores account email and keeps prior verified email when callback omits it`() {
        val accountId = insertAccount("signup-snapshot@example.com")
        val identityId = insertIdentity(accountId, "google-subject")

        val found = port.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SocialSubject.of("google-subject"))

        assertThat(found?.id).isEqualTo(identityId)
        assertThat(found?.accountId).isEqualTo(accountId)
        assertThat(port.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SocialSubject.of("other-subject"))).isNull()
        assertThat(
            port.updateAfterAuthentication(SocialIdentityAuthenticationCommand(identityId, NOW.plusMinutes(1), null)),
        ).isTrue()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT last_authenticated_at FROM account_social_identities WHERE id = ?",
                OffsetDateTime::class.java,
                identityId,
            ),
        ).isEqualTo(NOW.plusMinutes(1))
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT last_verified_email FROM account_social_identities WHERE id = ?",
                String::class.java,
                identityId,
            ),
        ).isEqualTo("verified@example.com")
    }

    @Test
    fun `successful Google callback replaces the last verified email without changing the account email`() {
        val accountId = insertAccount("contact@example.com")
        val identityId = insertIdentity(accountId, "google-subject")

        assertThat(
            port.updateAfterAuthentication(
                SocialIdentityAuthenticationCommand(identityId, NOW.plusMinutes(2), Email.of("new-google@example.com")),
            ),
        ).isTrue()

        val identity = port.findByAccountIdAndProvider(accountId, SocialAuthProvider.GOOGLE)
        assertThat(identity?.lastVerifiedEmail).isEqualTo(Email.of("new-google@example.com"))
        assertThat(identity?.lastVerifiedEmailAt).isEqualTo(NOW.plusMinutes(2))
        assertThat(
            jdbcTemplate.queryForObject("SELECT email FROM accounts WHERE id = ?", String::class.java, accountId),
        ).isEqualTo("contact@example.com")
    }

    @Test
    fun `older callback succeeds without rolling verified identity back`() {
        val accountId = insertAccount("contact@example.com")
        val identityId = insertIdentity(accountId, "google-subject")
        val latestAt = NOW.plusMinutes(2)

        assertThat(
            port.updateAfterAuthentication(
                SocialIdentityAuthenticationCommand(identityId, latestAt, Email.of("latest-google@example.com")),
            ),
        ).isTrue()
        assertThat(
            port.updateAfterAuthentication(
                SocialIdentityAuthenticationCommand(identityId, NOW.plusMinutes(1), Email.of("older-google@example.com")),
            ),
        ).isTrue()

        val identity = port.findByAccountIdAndProvider(accountId, SocialAuthProvider.GOOGLE)
        assertThat(identity?.lastAuthenticatedAt).isEqualTo(latestAt)
        assertThat(identity?.lastVerifiedEmail).isEqualTo(Email.of("latest-google@example.com"))
        assertThat(identity?.lastVerifiedEmailAt).isEqualTo(latestAt)
        assertThat(
            jdbcTemplate.queryForObject("SELECT email FROM accounts WHERE id = ?", String::class.java, accountId),
        ).isEqualTo("contact@example.com")
    }

    @Test
    fun `email clock advances independently when latest authentication omitted email`() {
        val accountId = insertAccount("contact@example.com")
        val identityId = insertIdentity(accountId, "google-subject")
        val latestAuthenticationAt = NOW.plusMinutes(2)
        val laterVerifiedEmailAt = NOW.plusMinutes(1)

        assertThat(
            port.updateAfterAuthentication(
                SocialIdentityAuthenticationCommand(identityId, latestAuthenticationAt, null),
            ),
        ).isTrue()
        assertThat(
            port.updateAfterAuthentication(
                SocialIdentityAuthenticationCommand(
                    identityId,
                    laterVerifiedEmailAt,
                    Email.of("later-verified@example.com"),
                ),
            ),
        ).isTrue()

        val identity = port.findByAccountIdAndProvider(accountId, SocialAuthProvider.GOOGLE)
        assertThat(identity?.lastAuthenticatedAt).isEqualTo(latestAuthenticationAt)
        assertThat(identity?.lastVerifiedEmail).isEqualTo(Email.of("later-verified@example.com"))
        assertThat(identity?.lastVerifiedEmailAt).isEqualTo(laterVerifiedEmailAt)
    }

    @Test
    fun `verified email lookup returns every matching Google identity through its dedicated index contract`() {
        val first = insertAccount("first-contact@example.com")
        val second = insertAccount("second-contact@example.com")
        insertIdentity(first, "first-subject")
        insertIdentity(second, "second-subject")

        val found = port.findAllByProviderAndVerifiedEmail(SocialAuthProvider.GOOGLE, Email.of("verified@example.com"))

        assertThat(found.map { it.accountId }).containsExactlyInAnyOrder(first, second)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM pg_indexes WHERE indexname = 'idx_account_social_identities_provider_verified_email'",
                Int::class.java,
            ),
        ).isEqualTo(1)
    }

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertIdentity(
        accountId: Long,
        subject: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO account_social_identities
                    (account_id, provider, subject, created_at, last_authenticated_at,
                     last_verified_email, last_verified_email_at, updated_at)
                VALUES (?, 'GOOGLE', ?, ?, ?, 'verified@example.com', ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                accountId,
                subject,
                NOW,
                NOW,
                NOW,
                NOW,
            ),
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}
