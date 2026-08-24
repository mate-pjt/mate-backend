package kr.co.mate.mate_api.adapter.out.persistence.auth.oauth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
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
    fun `provider subject lookup ignores account email and updates only authentication timestamp`() {
        val accountId = insertAccount("signup-snapshot@example.com")
        val identityId = insertIdentity(accountId, "google-subject")

        val found = port.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SocialSubject.of("google-subject"))

        assertThat(found?.id).isEqualTo(identityId)
        assertThat(found?.accountId).isEqualTo(accountId)
        assertThat(port.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SocialSubject.of("other-subject"))).isNull()
        assertThat(port.updateLastAuthenticatedAt(identityId, NOW.plusMinutes(1))).isTrue()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT last_authenticated_at FROM account_social_identities WHERE id = ?",
                OffsetDateTime::class.java,
                identityId,
            ),
        ).isEqualTo(NOW.plusMinutes(1))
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
                    (account_id, provider, subject, created_at, last_authenticated_at, updated_at)
                VALUES (?, 'GOOGLE', ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                accountId,
                subject,
                NOW,
                NOW,
                NOW,
            ),
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}
