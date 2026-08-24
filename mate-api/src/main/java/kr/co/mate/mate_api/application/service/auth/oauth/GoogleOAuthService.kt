package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.oauth.CompleteGoogleOAuthUseCase
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.StartGoogleOAuthUseCase
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleAuthorizationUriCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.global.config.properties.GoogleOAuthProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** DB transaction 밖에서 Google 호출을 수행하고 짧은 상태 전이 transaction들을 순서대로 조율한다. */
@Service
class GoogleOAuthService(
    private val oauthPort: GoogleOAuthPort,
    private val oauthSecrets: OAuthSecretPort,
    private val sessionSecrets: AuthenticationSecretPort,
    private val authorizationTransactions: OAuthAuthorizationTransactionService,
    private val loginTransactions: GoogleOAuthLoginTransactionService,
    private val returnToPolicy: InternalReturnToPolicy,
    private val properties: GoogleOAuthProperties,
    private val clock: Clock,
    private val auditPort: AuthenticationAuditPort = AuthenticationAuditPort.NO_OP,
) : StartGoogleOAuthUseCase,
    CompleteGoogleOAuthUseCase {
    /** Google 이동 URI를 먼저 만들고 일회용 요청은 별도 짧은 transaction으로 저장한다. */
    override fun start(command: GoogleOAuthStartCommand): GoogleOAuthStartResult {
        val transactionId = UUID.randomUUID()
        val generated = oauthSecrets.generateAuthorizationSecrets(transactionId)
        val authorizationUri =
            oauthPort.buildAuthorizationUri(
                GoogleAuthorizationUriCommand(generated.state, generated.nonce, generated.pkceChallenge),
            )
        val issuedAt = OffsetDateTime.now(clock)
        val expiresAt = issuedAt.plus(properties.authorizationValidity)
        authorizationTransactions.create(
            OAuthAuthorizationInsertCommand(
                id = transactionId,
                provider = SocialAuthProvider.GOOGLE,
                stateDigest = generated.stateDigest,
                browserBindingDigest = generated.browserBindingDigest,
                nonceDigest = generated.nonceDigest,
                encryptedPkceVerifier = generated.encryptedPkceVerifier,
                returnTo = returnToPolicy.normalize(command.returnTo),
                issuedAt = issuedAt,
                expiresAt = expiresAt,
            ),
        )
        auditPort.record(AuthenticationAuditEvent.OAuthAuthorizationStarted(transactionId))
        return GoogleOAuthStartResult(authorizationUri, generated.browserBinding, expiresAt)
    }

    /** callback 요청을 먼저 claim한 뒤 Google I/O를 수행하고 기존 Account session 또는 신규 가입 후보를 확정한다. */
    override fun complete(command: GoogleOAuthCallbackCommand): GoogleOAuthCallbackResult {
        val claimed =
            try {
                claim(command)
            } catch (exception: MateException) {
                return GoogleOAuthCallbackResult.Failed(exception.toOAuthPublicError())
            }
        if (!command.providerError.isNullOrBlank()) {
            failQuietly(claimed.transactionId)
            return GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_AUTHORIZATION_DECLINED)
        }
        val code = command.code?.takeIf { it.isNotBlank() }
        if (code == null) {
            failQuietly(claimed.transactionId)
            return GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        }

        return try {
            val verifier = oauthSecrets.decryptPkceVerifier(claimed.transactionId, claimed.encryptedPkceVerifier)
            val identity =
                oauthPort.exchangeAndVerify(
                    GoogleCodeExchangeCommand(code, verifier, claimed.expectedNonceDigest),
                )
            val sessionId = UUID.randomUUID()
            val refreshToken = sessionSecrets.generateRefreshToken(sessionId)
            val socialSignupTransactionId = UUID.randomUUID()
            val socialSignupToken = sessionSecrets.generateSocialSignupToken()
            when (
                val outcome =
                    loginTransactions.complete(
                        claimed.transactionId,
                        identity,
                        sessionId,
                        refreshToken,
                        socialSignupTransactionId,
                        socialSignupToken.digest,
                    )
            ) {
                is GoogleOAuthLoginTransactionOutcome.ExistingAccount -> {
                    auditPort.record(AuthenticationAuditEvent.LoginSucceeded(outcome.accountId, outcome.session.sessionId))
                    outcome.session.replacedSessionId?.let { previous ->
                        auditPort.record(
                            AuthenticationAuditEvent.WebSessionReplaced(outcome.accountId, previous, outcome.session.sessionId),
                        )
                    }
                    GoogleOAuthCallbackResult.ExistingAccount(
                        accountId = outcome.accountId,
                        sessionId = outcome.session.sessionId,
                        refreshToken =
                            BrowserRefreshToken(
                                outcome.session.refreshToken.sessionId,
                                outcome.session.refreshToken.value,
                            ),
                        refreshExpiresAt = outcome.session.refreshExpiresAt,
                        returnTo = claimed.returnTo,
                    )
                }
                is GoogleOAuthLoginTransactionOutcome.NewAccount ->
                    GoogleOAuthCallbackResult.NewAccount(
                        signupToken = socialSignupToken.value,
                        signupExpiresAt = outcome.expiresAt,
                        returnTo = claimed.returnTo,
                    )
                GoogleOAuthLoginTransactionOutcome.VerifiedEmailRequired ->
                    GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.SOCIAL_SIGNUP_VERIFIED_EMAIL_REQUIRED)
                GoogleOAuthLoginTransactionOutcome.SignupTicketConflict ->
                    GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_CALLBACK_FAILED)
                GoogleOAuthLoginTransactionOutcome.AccountNotActive ->
                    GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
            }
        } catch (exception: MateException) {
            failQuietly(claimed.transactionId)
            GoogleOAuthCallbackResult.Failed(exception.toOAuthPublicError())
        } catch (exception: RuntimeException) {
            failQuietly(claimed.transactionId)
            auditPort.record(AuthenticationAuditEvent.OAuthCallbackFailed(claimed.transactionId, exception.javaClass.simpleName))
            GoogleOAuthCallbackResult.Failed(AuthenticationErrorCode.OAUTH_CALLBACK_FAILED)
        }
    }

    /** callback secret 형식을 검증하고 DB에서 한 번만 사용할 수 있는 요청으로 claim한다. */
    private fun claim(command: GoogleOAuthCallbackCommand): ClaimedOAuthAuthorization {
        val state = command.state ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        val browserBinding = command.browserBinding ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        return authorizationTransactions.claim(
            oauthSecrets.digestState(state),
            oauthSecrets.digestBrowserBinding(browserBinding),
        )
    }

    /** callback 외부 실패가 원래 오류 응답을 가리지 않도록 terminal 전이를 best-effort로 끝낸다. */
    private fun failQuietly(transactionId: UUID) {
        runCatching { authorizationTransactions.fail(transactionId) }
            .onFailure { failure ->
                auditPort.record(AuthenticationAuditEvent.OAuthCallbackFailed(transactionId, failure.javaClass.simpleName))
            }
    }

    /** OAuth callback에서 공개할 수 없는 내부 오류를 하나의 안정적인 오류로 축소한다. */
    private fun MateException.toOAuthPublicError(): AuthenticationErrorCode =
        (errorCode as? AuthenticationErrorCode)
            ?.takeIf { it in PUBLIC_OAUTH_ERRORS }
            ?: AuthenticationErrorCode.OAUTH_CALLBACK_FAILED

    private companion object {
        val PUBLIC_OAUTH_ERRORS =
            setOf(
                AuthenticationErrorCode.OAUTH_REQUEST_INVALID,
                AuthenticationErrorCode.OAUTH_REQUEST_EXPIRED,
                AuthenticationErrorCode.OAUTH_AUTHORIZATION_DECLINED,
                AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE,
                AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID,
                AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE,
            )
    }
}
