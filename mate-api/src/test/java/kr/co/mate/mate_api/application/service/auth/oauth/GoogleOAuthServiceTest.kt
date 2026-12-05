package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartCommand
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.GeneratedOAuthAuthorizationSecrets
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleAuthorizationUriCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.NaverOAuthPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.config.properties.GoogleOAuthProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.net.URI
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class GoogleOAuthServiceTest {
    private val oauthPort = mock(GoogleOAuthPort::class.java)
    private val naverPort = mock(NaverOAuthPort::class.java)
    private val oauthSecrets = mock(OAuthSecretPort::class.java)
    private val authorizationTransactions = mock(OAuthAuthorizationTransactionService::class.java)
    private val loginTransactions = mock(GoogleOAuthLoginTransactionService::class.java)
    private val auditPort = mock(AuthenticationAuditPort::class.java)
    private val service =
        GoogleOAuthService(
            oauthPort,
            oauthSecrets,
            authorizationTransactions,
            loginTransactions,
            InternalReturnToPolicy(),
            OAuthFrontendOriginPolicy(AuthenticationHttpProperties(ORIGIN, true, true, allowedFrontendOrigins = listOf(ORIGIN))),
            properties(),
            Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
            auditPort,
            naverPort,
        )

    @Test
    fun `start replaces external returnTo and persists only digests before returning Google URI`() {
        `when`(oauthSecrets.generateAuthorizationSecrets(anyUuid())).thenReturn(GENERATED)
        `when`(oauthPort.buildAuthorizationUri(anyAuthorizationCommand())).thenReturn(GOOGLE_URI)

        val result = service.start(GoogleOAuthStartCommand("https://evil.example/path", ORIGIN))

        val insert = captureAuthorizationInsert()
        assertThat(insert.returnTo).isEqualTo("/bids")
        assertThat(insert.stateDigest).isEqualTo(GENERATED.stateDigest)
        assertThat(insert.toString()).doesNotContain(GENERATED.encryptedPkceVerifier)
        assertThat(result.authorizationUri).isEqualTo(GOOGLE_URI)
        assertThat(result.browserBinding).isEqualTo(GENERATED.browserBinding)
    }

    @Test
    fun `existing subject logs in even when Google email is missing or unverified`() {
        stubClaim()
        val identity = GoogleOAuthIdentity(SocialSubject.of("google-subject"), null, "Mate User", null)
        `when`(oauthPort.exchangeAndVerify(anyExchangeCommand())).thenReturn(identity)
        `when`(
            loginTransactions.complete(
                anyUuid(),
                anyIdentity(),
                providerMatcher(SocialAuthProvider.GOOGLE),
            ),
        ).thenReturn(GoogleOAuthLoginTransactionOutcome.ExistingAccount(7L, NOW.plusMinutes(5)))

        val result = service.complete(callback()) as GoogleOAuthCallbackResult.ExistingAccount

        assertThat(result.accountId).isEqualTo(7L)
        assertThat(result.returnTo).isEqualTo("/bids?tab=overview")
        assertThat(result.completionExpiresAt).isEqualTo(NOW.plusMinutes(5))
        inOrder(authorizationTransactions, oauthPort, loginTransactions).apply {
            verify(authorizationTransactions).claim(STATE_DIGEST, mapOf(TRANSACTION_ID to BROWSER))
            verify(oauthPort).exchangeAndVerify(anyExchangeCommand())
            verify(loginTransactions).complete(anyUuid(), anyIdentity(), providerMatcher(SocialAuthProvider.GOOGLE))
        }
    }

    @Test
    fun `new subject returns signup outcome without issuing browser session`() {
        stubClaim()
        val identity =
            GoogleOAuthIdentity(
                SocialSubject.of("new-google-subject"),
                kr.co.mate.mate_api.domain.common.vo.Email
                    .of("new@example.com"),
                null,
                null,
            )
        `when`(oauthPort.exchangeAndVerify(anyExchangeCommand())).thenReturn(identity)
        `when`(loginTransactions.complete(anyUuid(), anyIdentity(), providerMatcher(SocialAuthProvider.GOOGLE)))
            .thenReturn(GoogleOAuthLoginTransactionOutcome.NewAccount(NOW.plusMinutes(15)))

        val result = service.complete(callback()) as GoogleOAuthCallbackResult.NewAccount

        assertThat(result.flowId).isEqualTo(TRANSACTION_ID)
        assertThat(result.signupExpiresAt).isEqualTo(NOW.plusMinutes(15))
        assertThat(result.returnTo).isEqualTo("/bids?tab=overview")
    }

    @Test
    fun `provider cancellation claims and terminates request without exchanging code`() {
        stubClaim()

        val result = service.complete(GoogleOAuthCallbackCommand(null, STATE, mapOf(TRANSACTION_ID to BROWSER), "access_denied"))

        assertThat(
            result,
        ).isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_AUTHORIZATION_DECLINED, ORIGIN, TRANSACTION_ID))
        verify(authorizationTransactions).fail(TRANSACTION_ID)
        verifyNoInteractions(oauthPort, loginTransactions)
    }

    @Test
    fun `missing callback binding and blank authorization code return stable request errors`() {
        val error =
            assertThrows<MateException> {
                service.complete(GoogleOAuthCallbackCommand("code", null, mapOf(TRANSACTION_ID to BROWSER), null))
            }
        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)

        stubClaim()
        val blankCode = service.complete(GoogleOAuthCallbackCommand("  ", STATE, mapOf(TRANSACTION_ID to BROWSER), null))
        assertThat(
            blankCode,
        ).isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_REQUEST_INVALID, ORIGIN, TRANSACTION_ID))
        verify(authorizationTransactions).fail(TRANSACTION_ID)
        verifyNoInteractions(oauthPort, loginTransactions)
    }

    @Test
    fun `provider errors retain approved public code while unexpected errors are reduced and audited`() {
        stubClaim()
        `when`(oauthPort.exchangeAndVerify(anyExchangeCommand()))
            .thenThrow(MateException(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE))
            .thenThrow(IllegalStateException("unexpected provider response"))

        val providerFailure = service.complete(callback())
        val unexpectedFailure = service.complete(callback())

        assertThat(providerFailure)
            .isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE, ORIGIN, TRANSACTION_ID))
        assertThat(unexpectedFailure)
            .isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_CALLBACK_FAILED, ORIGIN, TRANSACTION_ID))
        verify(authorizationTransactions, org.mockito.Mockito.times(2)).fail(TRANSACTION_ID)
        verify(auditPort).record(AuthenticationAuditEvent.OAuthCallbackFailed(TRANSACTION_ID, "IllegalStateException"))
    }

    @Test
    fun `signup terminal outcomes map to exact callback error contracts`() {
        stubClaim()
        val identity = GoogleOAuthIdentity(SocialSubject.of("new-google-subject"), null, null, null)
        `when`(oauthPort.exchangeAndVerify(anyExchangeCommand())).thenReturn(identity)
        `when`(loginTransactions.complete(anyUuid(), anyIdentity(), providerMatcher(SocialAuthProvider.GOOGLE)))
            .thenReturn(
                GoogleOAuthLoginTransactionOutcome.VerifiedEmailRequired,
                GoogleOAuthLoginTransactionOutcome.SignupTicketConflict,
                GoogleOAuthLoginTransactionOutcome.AccountNotActive,
            )

        assertThat(service.complete(callback()))
            .isEqualTo(
                GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.SOCIAL_SIGNUP_VERIFIED_EMAIL_REQUIRED, ORIGIN, TRANSACTION_ID),
            )
        assertThat(service.complete(callback()))
            .isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_CALLBACK_FAILED, ORIGIN, TRANSACTION_ID))
        assertThat(service.complete(callback()))
            .isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE, ORIGIN, TRANSACTION_ID))
    }

    @Test
    fun `callback stores authentication without issuing refresh token or login audit`() {
        stubClaim()
        val identity = GoogleOAuthIdentity(SocialSubject.of("google-subject"), null, null, null)
        `when`(oauthPort.exchangeAndVerify(anyExchangeCommand())).thenReturn(identity)
        `when`(loginTransactions.complete(anyUuid(), anyIdentity(), providerMatcher(SocialAuthProvider.GOOGLE)))
            .thenReturn(GoogleOAuthLoginTransactionOutcome.ExistingAccount(7L, NOW.plusMinutes(5)))

        service.complete(callback())

        verifyNoInteractions(auditPort)
    }

    @Test
    fun `unapproved return origin fails before secrets Google or persistence`() {
        val error =
            assertThrows<MateException> {
                service.start(GoogleOAuthStartCommand("/bids", "https://evil.example"))
            }
        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        verifyNoInteractions(oauthPort, oauthSecrets, authorizationTransactions)
    }

    @Test
    fun `public callback error allowlist exposes only recoverable OAuth outcomes`() {
        val allowlist = companionValue<Set<AuthenticationErrorCode>>(GoogleOAuthService::class.java, "getPUBLIC_OAUTH_ERRORS")

        assertThat(allowlist)
            .containsExactlyInAnyOrder(
                AuthenticationErrorCode.OAUTH_REQUEST_INVALID,
                AuthenticationErrorCode.OAUTH_REQUEST_EXPIRED,
                AuthenticationErrorCode.OAUTH_AUTHORIZATION_DECLINED,
                AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE,
                AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID,
                AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE,
            )
    }

    private fun stubClaim() {
        `when`(oauthSecrets.digestState(STATE)).thenReturn(STATE_DIGEST)
        `when`(oauthSecrets.digestBrowserBinding(BROWSER)).thenReturn(BROWSER_DIGEST)
        `when`(authorizationTransactions.claim(STATE_DIGEST, mapOf(TRANSACTION_ID to BROWSER))).thenReturn(CLAIMED)
        `when`(oauthSecrets.decryptPkceVerifier(TRANSACTION_ID, "encrypted-verifier")).thenReturn("P".repeat(43))
    }

    private fun callback() = GoogleOAuthCallbackCommand("code", STATE, mapOf(TRANSACTION_ID to BROWSER), null)

    private fun captureAuthorizationInsert(): OAuthAuthorizationInsertCommand {
        val invocation =
            org.mockito.Mockito
                .mockingDetails(authorizationTransactions)
                .invocations
                .single { it.method.name == "create" }
        return invocation.getArgument(0)
    }

    private fun properties() =
        GoogleOAuthProperties(
            clientId = "google-client",
            clientSecret = "google-secret",
            redirectUri = URI("http://localhost:8080/api/v1/auth/oauth/google/callback"),
        )

    @Test
    fun `naver start and callback use only the naver transport and provider scoped state`() {
        val provider = SocialAuthProvider.NAVER
        val uri = URI("https://nid.naver.com/oauth2.0/authorize")
        `when`(oauthSecrets.generateAuthorizationSecrets(anyUuid())).thenReturn(GENERATED)
        `when`(naverPort.buildAuthorizationUri(anyAuthorizationCommand())).thenReturn(uri)
        val started = service.start(GoogleOAuthStartCommand("/bids", ORIGIN, provider))
        assertThat(started.authorizationUri).isEqualTo(uri)
        assertThat(captureAuthorizationInsert().provider).isEqualTo(provider)
        `when`(oauthSecrets.digestState(STATE)).thenReturn(STATE_DIGEST)
        `when`(authorizationTransactions.claim(STATE_DIGEST, mapOf(TRANSACTION_ID to BROWSER), provider)).thenReturn(CLAIMED)
        `when`(oauthSecrets.decryptPkceVerifier(TRANSACTION_ID, "encrypted-verifier")).thenReturn("verifier")
        val identity = GoogleOAuthIdentity(SocialSubject.of("naver-sub"), null, null, null)
        `when`(naverPort.exchangeAndVerify(anyExchangeCommand())).thenReturn(identity)
        `when`(loginTransactions.complete(TRANSACTION_ID, identity, provider))
            .thenReturn(GoogleOAuthLoginTransactionOutcome.ExistingAccount(7L, NOW.plusMinutes(5)))
        val result = service.complete(GoogleOAuthCallbackCommand("code", STATE, mapOf(TRANSACTION_ID to BROWSER), null, provider))
        assertThat(result).isInstanceOf(GoogleOAuthCallbackResult.ExistingAccount::class.java)
        verifyNoInteractions(oauthPort)
    }

    @Test
    fun `네이버가 꺼진 서버는 복귀 주소 확인 뒤 시작과 콜백 모두 미설정 오류를 낸다`() {
        val disabled =
            GoogleOAuthService(
                oauthPort,
                oauthSecrets,
                authorizationTransactions,
                loginTransactions,
                InternalReturnToPolicy(),
                OAuthFrontendOriginPolicy(AuthenticationHttpProperties(ORIGIN, true, true, allowedFrontendOrigins = listOf(ORIGIN))),
                properties(),
                Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
                auditPort,
            )
        val badOrigin =
            assertThrows<MateException> {
                disabled.start(GoogleOAuthStartCommand("/bids", "https://evil.example", SocialAuthProvider.NAVER))
            }
        assertThat(badOrigin.errorCode).isNotEqualTo(AuthenticationErrorCode.OAUTH_PROVIDER_NOT_CONFIGURED)
        val started = assertThrows<MateException> { disabled.start(GoogleOAuthStartCommand("/bids", ORIGIN, SocialAuthProvider.NAVER)) }
        assertThat(started.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_PROVIDER_NOT_CONFIGURED)
        val callback =
            assertThrows<MateException> {
                disabled.complete(
                    GoogleOAuthCallbackCommand("code", STATE, mapOf(TRANSACTION_ID to BROWSER), null, SocialAuthProvider.NAVER),
                )
            }
        assertThat(callback.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_PROVIDER_NOT_CONFIGURED)
        verifyNoInteractions(oauthSecrets, authorizationTransactions, loginTransactions, oauthPort)
    }

    private fun providerMatcher(provider: SocialAuthProvider): SocialAuthProvider {
        eq(provider)
        return provider
    }

    private fun anyUuid(): UUID {
        any<UUID>()
        return UUID.randomUUID()
    }

    private fun anyAuthorizationCommand(): GoogleAuthorizationUriCommand {
        any<GoogleAuthorizationUriCommand>()
        return GoogleAuthorizationUriCommand("S".repeat(43), "N".repeat(43), "C".repeat(43))
    }

    private fun anyExchangeCommand(): GoogleCodeExchangeCommand {
        any<GoogleCodeExchangeCommand>()
        return GoogleCodeExchangeCommand("code", "P".repeat(43), "nonce-digest")
    }

    private fun anyIdentity(): GoogleOAuthIdentity {
        any<GoogleOAuthIdentity>()
        return GoogleOAuthIdentity(SocialSubject.of("fallback"), null, null, null)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> companionValue(
        owner: Class<*>,
        getterName: String,
    ): T {
        val field = owner.getDeclaredField("Companion").apply { trySetAccessible() }
        val companion = field.get(null)
        return companion.javaClass.getMethod(getterName).invoke(companion) as T
    }

    private companion object {
        const val ORIGIN = "https://mate.example"
        val TRANSACTION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        const val STATE = "S000000000000000000000000000000000000000000"
        const val BROWSER = "B000000000000000000000000000000000000000000"
        const val STATE_DIGEST = "state-digest"
        const val BROWSER_DIGEST = "browser-digest"
        val GOOGLE_URI: URI = URI("https://accounts.google.com/o/oauth2/v2/auth?client_id=test")
        val GENERATED =
            GeneratedOAuthAuthorizationSecrets(
                STATE,
                STATE_DIGEST,
                BROWSER,
                BROWSER_DIGEST,
                "N000000000000000000000000000000000000000000",
                "nonce-digest",
                "pkce-challenge",
                "encrypted-verifier",
            )
        val CLAIMED =
            ClaimedOAuthAuthorization(
                TRANSACTION_ID,
                "nonce-digest",
                "encrypted-verifier",
                "/bids?tab=overview",
                ORIGIN,
            )
    }
}
