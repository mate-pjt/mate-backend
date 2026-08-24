package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartCommand
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.GeneratedOAuthAuthorizationSecrets
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleAuthorizationUriCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedSignupToken
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssueResult
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.global.config.properties.GoogleOAuthProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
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
    private val oauthSecrets = mock(OAuthSecretPort::class.java)
    private val sessionSecrets = mock(AuthenticationSecretPort::class.java)
    private val authorizationTransactions = mock(OAuthAuthorizationTransactionService::class.java)
    private val loginTransactions = mock(GoogleOAuthLoginTransactionService::class.java)
    private val auditPort = mock(AuthenticationAuditPort::class.java)
    private val service =
        GoogleOAuthService(
            oauthPort,
            oauthSecrets,
            sessionSecrets,
            authorizationTransactions,
            loginTransactions,
            InternalReturnToPolicy(),
            properties(),
            Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
            auditPort,
        )

    @Test
    fun `start replaces external returnTo and persists only digests before returning Google URI`() {
        `when`(oauthSecrets.generateAuthorizationSecrets(anyUuid())).thenReturn(GENERATED)
        `when`(oauthPort.buildAuthorizationUri(anyAuthorizationCommand())).thenReturn(GOOGLE_URI)

        val result = service.start(GoogleOAuthStartCommand("https://evil.example/path"))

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
        `when`(sessionSecrets.generateRefreshToken(anyUuid())).thenAnswer { invocation ->
            val sessionId = invocation.getArgument<UUID>(0)
            GeneratedRefreshToken(sessionId, "$sessionId.${"R".repeat(43)}", "refresh-digest")
        }
        `when`(
            loginTransactions.complete(
                anyUuid(),
                anyIdentity(),
                anyUuid(),
                anyRefreshToken(),
                anyUuid(),
                anyStringValue(),
            ),
        ).thenAnswer { invocation ->
            val sessionId = invocation.getArgument<UUID>(2)
            val token = invocation.getArgument<GeneratedRefreshToken>(3)
            GoogleOAuthLoginTransactionOutcome.ExistingAccount(
                7L,
                BrowserLoginSessionIssueResult(sessionId, token, NOW.plusDays(7), null),
            )
        }

        val result = service.complete(callback()) as GoogleOAuthCallbackResult.ExistingAccount

        assertThat(result.accountId).isEqualTo(7L)
        assertThat(result.returnTo).isEqualTo("/bids?tab=overview")
        assertThat(result.refreshToken).isInstanceOf(BrowserRefreshToken::class.java)
        inOrder(authorizationTransactions, oauthPort, loginTransactions).apply {
            verify(authorizationTransactions).claim(STATE_DIGEST, BROWSER_DIGEST)
            verify(oauthPort).exchangeAndVerify(anyExchangeCommand())
            verify(loginTransactions).complete(anyUuid(), anyIdentity(), anyUuid(), anyRefreshToken(), anyUuid(), anyStringValue())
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
        `when`(sessionSecrets.generateRefreshToken(anyUuid())).thenAnswer { invocation ->
            val sessionId = invocation.getArgument<UUID>(0)
            GeneratedRefreshToken(sessionId, "$sessionId.${"R".repeat(43)}", "refresh-digest")
        }
        `when`(loginTransactions.complete(anyUuid(), anyIdentity(), anyUuid(), anyRefreshToken(), anyUuid(), anyStringValue()))
            .thenReturn(GoogleOAuthLoginTransactionOutcome.NewAccount(NOW.plusMinutes(15)))

        val result = service.complete(callback()) as GoogleOAuthCallbackResult.NewAccount

        assertThat(result.signupToken).isNotBlank()
        assertThat(result.returnTo).isEqualTo("/bids?tab=overview")
    }

    @Test
    fun `provider cancellation claims and terminates request without exchanging code`() {
        stubClaim()

        val result = service.complete(GoogleOAuthCallbackCommand(null, STATE, BROWSER, "access_denied"))

        assertThat(result).isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_AUTHORIZATION_DECLINED))
        verify(authorizationTransactions).fail(TRANSACTION_ID)
        verifyNoInteractions(oauthPort, loginTransactions, sessionSecrets)
    }

    @Test
    fun `missing callback binding and blank authorization code return stable request errors`() {
        val missingBinding = service.complete(GoogleOAuthCallbackCommand("code", null, BROWSER, null))
        assertThat(missingBinding).isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_REQUEST_INVALID))

        stubClaim()
        val blankCode = service.complete(GoogleOAuthCallbackCommand("  ", STATE, BROWSER, null))
        assertThat(blankCode).isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_REQUEST_INVALID))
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
            .isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE))
        assertThat(unexpectedFailure)
            .isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_CALLBACK_FAILED))
        verify(authorizationTransactions, org.mockito.Mockito.times(2)).fail(TRANSACTION_ID)
        verify(auditPort).record(AuthenticationAuditEvent.OAuthCallbackFailed(TRANSACTION_ID, "IllegalStateException"))
    }

    @Test
    fun `signup terminal outcomes map to exact callback error contracts`() {
        stubClaim()
        val identity = GoogleOAuthIdentity(SocialSubject.of("new-google-subject"), null, null, null)
        `when`(oauthPort.exchangeAndVerify(anyExchangeCommand())).thenReturn(identity)
        `when`(sessionSecrets.generateRefreshToken(anyUuid())).thenAnswer { invocation ->
            val sessionId = invocation.getArgument<UUID>(0)
            GeneratedRefreshToken(sessionId, "$sessionId.${"R".repeat(43)}", "refresh-digest")
        }
        `when`(loginTransactions.complete(anyUuid(), anyIdentity(), anyUuid(), anyRefreshToken(), anyUuid(), anyStringValue()))
            .thenReturn(
                GoogleOAuthLoginTransactionOutcome.VerifiedEmailRequired,
                GoogleOAuthLoginTransactionOutcome.SignupTicketConflict,
                GoogleOAuthLoginTransactionOutcome.AccountNotActive,
            )

        assertThat(service.complete(callback()))
            .isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.SOCIAL_SIGNUP_VERIFIED_EMAIL_REQUIRED))
        assertThat(service.complete(callback()))
            .isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_CALLBACK_FAILED))
        assertThat(service.complete(callback()))
            .isEqualTo(GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE))
    }

    @Test
    fun `existing login replacement emits both login and replacement audit facts`() {
        stubClaim()
        val identity = GoogleOAuthIdentity(SocialSubject.of("google-subject"), null, null, null)
        `when`(oauthPort.exchangeAndVerify(anyExchangeCommand())).thenReturn(identity)
        `when`(sessionSecrets.generateRefreshToken(anyUuid())).thenAnswer { invocation ->
            val sessionId = invocation.getArgument<UUID>(0)
            GeneratedRefreshToken(sessionId, "$sessionId.${"R".repeat(43)}", "refresh-digest")
        }
        `when`(loginTransactions.complete(anyUuid(), anyIdentity(), anyUuid(), anyRefreshToken(), anyUuid(), anyStringValue()))
            .thenAnswer { invocation ->
                val sessionId = invocation.getArgument<UUID>(2)
                val token = invocation.getArgument<GeneratedRefreshToken>(3)
                GoogleOAuthLoginTransactionOutcome.ExistingAccount(
                    7L,
                    BrowserLoginSessionIssueResult(sessionId, token, NOW.plusDays(7), PREVIOUS_SESSION_ID),
                )
            }

        service.complete(callback())

        val auditEvents =
            org.mockito.Mockito
                .mockingDetails(auditPort)
                .invocations
                .filter { it.method.name == "record" }
                .map { it.getArgument<AuthenticationAuditEvent>(0) }
        assertThat(auditEvents).anyMatch { it is AuthenticationAuditEvent.LoginSucceeded }
        assertThat(auditEvents).anyMatch { it is AuthenticationAuditEvent.WebSessionReplaced }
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
        `when`(authorizationTransactions.claim(STATE_DIGEST, BROWSER_DIGEST)).thenReturn(CLAIMED)
        `when`(oauthSecrets.decryptPkceVerifier(TRANSACTION_ID, "encrypted-verifier")).thenReturn("P".repeat(43))
        `when`(sessionSecrets.generateSocialSignupToken()).thenReturn(GeneratedSignupToken("S".repeat(43), "signup-digest"))
    }

    private fun callback() = GoogleOAuthCallbackCommand("code", STATE, BROWSER, null)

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

    private fun anyRefreshToken(): GeneratedRefreshToken {
        any<GeneratedRefreshToken>()
        val id = UUID.randomUUID()
        return GeneratedRefreshToken(id, "$id.${"R".repeat(43)}", "digest")
    }

    private fun anyStringValue(): String {
        any<String>()
        return "digest"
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
        val TRANSACTION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val PREVIOUS_SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000148")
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
            )
    }
}
