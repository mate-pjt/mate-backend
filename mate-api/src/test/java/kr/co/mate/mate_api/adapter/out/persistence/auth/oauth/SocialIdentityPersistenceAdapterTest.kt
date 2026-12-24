package kr.co.mate.mate_api.adapter.out.persistence.auth.oauth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityAuthenticationCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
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

        val identity = port.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SocialSubject.of("google-subject"))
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

        val identity = port.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SocialSubject.of("google-subject"))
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

        val identity = port.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SocialSubject.of("google-subject"))
        assertThat(identity?.lastAuthenticatedAt).isEqualTo(latestAuthenticationAt)
        assertThat(identity?.lastVerifiedEmail).isEqualTo(Email.of("later-verified@example.com"))
        assertThat(identity?.lastVerifiedEmailAt).isEqualTo(laterVerifiedEmailAt)
    }

    @Test
    @DisplayName("초대·신청 이메일은 제공자와 상관없이 쓰되, 한 계정에 둘이면 Google 이메일 하나만 쓴다")
    fun findMembershipEmail_prefersGoogleAndFallsBackToNaver() {
        val naverOnly = insertAccount("naver-contact@example.com")
        val both = insertAccount("both-contact@example.com")
        val googleWithoutEmail = insertAccount("old-contact@example.com")
        insertIdentity(naverOnly, "naver-only", SocialAuthProvider.NAVER, "naver@example.com")
        // 네이버로 더 늦게 로그인해도 Google 이메일을 계속 쓴다.
        insertIdentity(both, "both-google", SocialAuthProvider.GOOGLE, "google@example.com")
        insertIdentity(both, "both-naver", SocialAuthProvider.NAVER, "both-naver@example.com", NOW.plusDays(1))
        insertIdentity(googleWithoutEmail, "old-google", SocialAuthProvider.GOOGLE, null)
        insertIdentity(googleWithoutEmail, "old-naver", SocialAuthProvider.NAVER, "old-naver@example.com")

        assertThat(port.findMembershipEmail(naverOnly)).isEqualTo(Email.of("naver@example.com"))
        assertThat(port.findMembershipEmail(both)).isEqualTo(Email.of("google@example.com"))
        assertThat(port.findMembershipEmail(googleWithoutEmail)).isEqualTo(Email.of("old-naver@example.com"))
        assertThat(port.findMembershipEmail(insertAccount("no-identity@example.com"))).isNull()

        assertThat(port.findAccountIdsByMembershipEmail(Email.of("naver@example.com"))).containsExactly(naverOnly)
        // 이 계정은 Google 이메일을 쓰므로 네이버 이메일로 온 초대의 대상이 아니다.
        assertThat(port.findAccountIdsByMembershipEmail(Email.of("both-naver@example.com"))).isEmpty()
        assertThat(port.findAccountIdsByMembershipEmail(Email.of("both-contact@example.com"))).isEmpty()
    }

    @Test
    @DisplayName("같은 이메일의 Google 계정과 네이버 계정이 따로 있으면 Google 계정을 초대 대상으로 찾는다")
    fun findAccountIdsByMembershipEmail_sameEmailAccounts_returnsGoogleAccount() {
        val email = Email.of("same@example.com")
        val naver = insertAccount("naver-same@example.com")
        insertIdentity(naver, "naver-same", SocialAuthProvider.NAVER, email.value)
        assertThat(port.findAccountIdsByMembershipEmail(email)).containsExactly(naver)

        val google = insertAccount("google-same@example.com")
        insertIdentity(google, "google-same", SocialAuthProvider.GOOGLE, email.value)
        assertThat(port.findAccountIdsByMembershipEmail(email)).containsExactly(google)

        val secondGoogle = insertAccount("google-reassigned@example.com")
        insertIdentity(secondGoogle, "google-reassigned", SocialAuthProvider.GOOGLE, email.value)
        assertThat(port.findAccountIdsByMembershipEmail(email)).containsExactly(google, secondGoogle)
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
        provider: SocialAuthProvider = SocialAuthProvider.GOOGLE,
        email: String? = "verified@example.com",
        authenticatedAt: OffsetDateTime = NOW,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO account_social_identities
                    (account_id, provider, subject, created_at, last_authenticated_at,
                     last_verified_email, last_verified_email_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                accountId,
                provider.name,
                subject,
                authenticatedAt,
                authenticatedAt,
                email,
                email?.let { authenticatedAt },
                authenticatedAt,
            ),
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}
