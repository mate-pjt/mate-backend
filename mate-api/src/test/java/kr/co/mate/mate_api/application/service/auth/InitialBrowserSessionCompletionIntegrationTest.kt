package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionCommand
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionUseCase
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.IssuedAccessToken
import kr.co.mate.mate_api.application.service.auth.oauth.GoogleOAuthLoginTransactionService
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@TestPropertySource(
    properties = [
        "mate.auth.http.frontend-origin=https://mate.example",
        "mate.auth.http.allowed-frontend-origins[0]=https://mate.example",
        "mate.auth.http.allowed-frontend-origins[1]=https://local.mate.example:3000",
        "mate.auth.naver.enabled=true",
        "mate.auth.naver.client-id=synthetic-naver-client",
        "mate.auth.naver.client-secret=synthetic-naver-secret",
        "mate.auth.naver.redirect-uri=http://localhost:8080/api/v1/auth/oauth/naver/callback",
    ],
)
class InitialBrowserSessionCompletionIntegrationTest {
    @Autowired private lateinit var callback: GoogleOAuthLoginTransactionService

    @Autowired private lateinit var completion: InitialBrowserSessionCompletionUseCase

    @Autowired private lateinit var authorizations: OAuthAuthorizationTransactionPort

    @Autowired private lateinit var oauthSecrets: OAuthSecretPort

    @Autowired private lateinit var secrets: AuthenticationSecretPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @MockitoBean private lateinit var accessTokens: AccessTokenIssuerPort

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE accounts CASCADE")
        jdbc.execute("TRUNCATE TABLE oauth_authorization_transactions, social_signup_transactions")
        `when`(accessTokens.issue(anyAccess())).thenReturn(IssuedAccessToken("signed.access.jwt", OffsetDateTime.now().plusMinutes(30)))
    }

    @Test
    fun `callback stores verified member and only completion creates refresh session`() {
        val flow = authenticate()
        assertThat(sessionCount()).isZero()
        assertThat(row(flow.id)["authenticated_account_id"]).isEqualTo(flow.accountId)
        assertThat(row(flow.id)["session_completed_at"]).isNull()

        val result = completion.complete(command(flow))
        assertThat(result.accountId).isEqualTo(flow.accountId)
        assertThat(sessionCount()).isEqualTo(1)
        assertThat(row(flow.id)["session_completed_at"]).isNotNull()
        val storedDigest =
            jdbc.queryForObject(
                "SELECT refresh_token_digest FROM account_login_sessions WHERE id = ?",
                String::class.java,
                result.loginSessionId,
            )
        assertThat(storedDigest).isEqualTo(secrets.parseRefreshToken(result.refreshToken.value)?.digest)
        assertThat(storedDigest).isNotEqualTo(result.refreshToken.value)
        assertInvalid { completion.complete(command(flow)) }
        assertThat(sessionCount()).isEqualTo(1)
    }

    @Test
    fun `previously linked Naver identity completes only on Naver once with its original browser`() {
        val flow = authenticate(provider = SocialAuthProvider.NAVER)
        assertThat(sessionCount()).isZero()
        assertInvalid { completion.complete(command(flow)) }
        val naver = InitialBrowserSessionCompletionCommand(flow.id, flow.binding, flow.origin, SocialAuthProvider.NAVER)
        assertThat(completion.complete(naver).accountId).isEqualTo(flow.accountId)
        assertInvalid { completion.complete(naver) }
        assertThat(sessionCount()).isEqualTo(1)
    }

    @Test
    fun `two simultaneous completion requests issue exactly one session`() {
        val flow = authenticate()
        val executor = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2)
        val release = CountDownLatch(1)
        try {
            val futures =
                (1..2).map {
                    executor.submit<String> {
                        ready.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                        try {
                            completion.complete(command(flow))
                            "completed"
                        } catch (exception: MateException) {
                            exception.errorCode.code
                        }
                    }
                }
            check(ready.await(10, TimeUnit.SECONDS))
            release.countDown()
            assertThat(futures.map { it.get(15, TimeUnit.SECONDS) })
                .containsExactlyInAnyOrder("completed", AuthenticationErrorCode.SESSION_INVALID.code)
            assertThat(sessionCount()).isEqualTo(1)
            assertThat(row(flow.id)["session_completed_at"]).isNotNull()
        } finally {
            release.countDown()
            executor.shutdownNow()
            executor.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `cookie and origin from another valid flow cannot consume the target`() {
        val first = authenticate()
        val second = authenticate(OTHER_ORIGIN)
        assertInvalid { completion.complete(InitialBrowserSessionCompletionCommand(first.id, second.binding, ORIGIN)) }
        val wrongOrigin =
            assertThrows<MateException> {
                completion.complete(InitialBrowserSessionCompletionCommand(first.id, first.binding, OTHER_ORIGIN))
            }
        assertThat(wrongOrigin.errorCode).isEqualTo(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
        assertThat(sessionCount()).isZero()
        assertThat(row(first.id)["session_completed_at"]).isNull()
        assertThat(completion.complete(command(second)).accountId).isEqualTo(second.accountId)
        assertThat(completion.complete(command(first)).accountId).isEqualTo(first.accountId)
        assertThat(sessionCount()).isEqualTo(2)
    }

    @Test
    fun `token issuance failure rolls back attempt consumption and permits retry`() {
        val first = authenticate()
        val existing = completion.complete(command(first))
        val flow = authenticate(accountId = first.accountId)
        `when`(accessTokens.issue(anyAccess())).thenThrow(IllegalStateException("synthetic signing failure"))
        assertThrows<IllegalStateException> { completion.complete(command(flow)) }
        assertThat(sessionCount()).isEqualTo(1)
        assertThat(revocation(existing.loginSessionId)).isNull()
        assertThat(row(flow.id)["session_completed_at"]).isNull()
        doReturn(IssuedAccessToken("signed.access.jwt", OffsetDateTime.now().plusMinutes(30))).`when`(accessTokens).issue(anyAccess())
        completion.complete(command(flow))
        assertThat(sessionCount()).isEqualTo(2)
        assertThat(revocation(existing.loginSessionId)).isEqualTo("REPLACED_BY_NEW_LOGIN")
    }

    @Test
    fun `later callback leaves current session active until later flow completes`() {
        val first = authenticate()
        val initial = completion.complete(command(first))
        val second = authenticate(accountId = first.accountId)
        assertThat(revocation(initial.loginSessionId)).isNull()
        val replacement = completion.complete(command(second))
        assertThat(revocation(initial.loginSessionId)).isEqualTo("REPLACED_BY_NEW_LOGIN")
        assertThat(revocation(replacement.loginSessionId)).isNull()
        assertInvalid { completion.complete(command(first)) }
        assertThat(revocation(replacement.loginSessionId)).isNull()
    }

    @Test
    fun `account suspended after callback cannot consume the ready attempt`() {
        val flow = authenticate()
        jdbc.update("UPDATE accounts SET status = 'SUSPENDED' WHERE id = ?", flow.accountId)
        val error = assertThrows<MateException> { completion.complete(command(flow)) }
        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        assertThat(row(flow.id)["session_completed_at"]).isNull()
        assertThat(sessionCount()).isZero()
    }

    private fun authenticate(
        origin: String = ORIGIN,
        accountId: Long? = null,
        provider: SocialAuthProvider = SocialAuthProvider.GOOGLE,
    ): ReadyFlow {
        val id = UUID.randomUUID()
        val issued = OffsetDateTime.now().minusSeconds(1)
        val account =
            accountId ?: requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email, status) VALUES (?, 'ACTIVE') RETURNING id",
                    Long::class.java,
                    "$id@example.com",
                ),
            )
        val subject = SocialSubject.of("subject-$account")
        if (accountId == null) {
            jdbc.update(
                "INSERT INTO account_social_identities(account_id, provider, subject, last_authenticated_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
                account,
                provider.name,
                subject.value,
                issued,
                issued,
                issued,
            )
        }
        val generated = oauthSecrets.generateAuthorizationSecrets(id)
        authorizations.insert(
            OAuthAuthorizationInsertCommand(
                id,
                provider,
                generated.stateDigest,
                generated.browserBindingDigest,
                generated.nonceDigest,
                generated.encryptedPkceVerifier,
                "/bids",
                origin,
                issued,
                issued.plusMinutes(5),
            ),
        )
        check(authorizations.markClaimed(id, issued.plusNanos(1)))
        callback.complete(id, GoogleOAuthIdentity(subject, null, null, null), provider)
        return ReadyFlow(id, generated.browserBinding, origin, account)
    }

    private fun command(flow: ReadyFlow) = InitialBrowserSessionCompletionCommand(flow.id, flow.binding, flow.origin)

    private fun row(id: UUID) =
        jdbc.queryForMap("SELECT authenticated_account_id, session_completed_at FROM oauth_authorization_transactions WHERE id = ?", id)

    private fun sessionCount() = jdbc.queryForObject("SELECT count(*) FROM account_login_sessions", Int::class.java)

    private fun revocation(id: UUID) =
        jdbc.queryForObject("SELECT revoke_reason FROM account_login_sessions WHERE id = ?", String::class.java, id)

    private fun assertInvalid(block: () -> Unit) =
        assertThat(assertThrows<MateException>(block).errorCode).isEqualTo(AuthenticationErrorCode.SESSION_INVALID)

    private fun anyAccess(): AccessTokenIssueCommand {
        any<AccessTokenIssueCommand>()
        return AccessTokenIssueCommand(1L, UUID.randomUUID(), OffsetDateTime.now())
    }

    private data class ReadyFlow(
        val id: UUID,
        val binding: String,
        val origin: String,
        val accountId: Long,
    )

    private companion object {
        const val ORIGIN = "https://mate.example"
        const val OTHER_ORIGIN = "https://local.mate.example:3000"
    }
}
