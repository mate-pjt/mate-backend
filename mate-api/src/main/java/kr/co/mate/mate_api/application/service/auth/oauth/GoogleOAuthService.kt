package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.application.port.input.auth.oauth.CompleteGoogleOAuthUseCase
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.StartGoogleOAuthUseCase
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleAuthorizationUriCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.NaverOAuthPort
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

/** DB transaction 밖에서 공급자 호출을 수행하고 짧은 상태 전이 transaction들을 순서대로 조율한다. */
@Service
class GoogleOAuthService(
    private val oauthPort: GoogleOAuthPort,
    private val oauthSecrets: OAuthSecretPort,
    private val authorizationTransactions: OAuthAuthorizationTransactionService,
    private val loginTransactions: GoogleOAuthLoginTransactionService,
    private val returnToPolicy: InternalReturnToPolicy,
    private val frontendOriginPolicy: OAuthFrontendOriginPolicy,
    private val properties: GoogleOAuthProperties,
    private val clock: Clock,
    private val auditPort: AuthenticationAuditPort = AuthenticationAuditPort.NO_OP,
    private val naverPort: NaverOAuthPort? = null,
) : StartGoogleOAuthUseCase,
    CompleteGoogleOAuthUseCase {
    /** 공급자 이동 URI를 먼저 만들고 일회용 요청은 별도 짧은 transaction으로 저장한다. */
    override fun start(command: GoogleOAuthStartCommand): GoogleOAuthStartResult {
        // 허용된 프론트로만 돌아갈 수 있도록 복귀 주소를 확인한 뒤 로그인 시도를 만든다.
        frontendOriginPolicy.validate(command.returnOrigin)
        // 복귀 주소를 확인한 뒤에만 미설정 오류를 알린다. 웹 adapter는 이 오류를 확인된 프론트로 돌려보낸다.
        if (command.provider == SocialAuthProvider.NAVER) requireNaver()

        val transactionId = UUID.randomUUID()
        val generated = oauthSecrets.generateAuthorizationSecrets(transactionId)
        val uriCommand = GoogleAuthorizationUriCommand(generated.state, generated.nonce, generated.pkceChallenge)
        val authorizationUri =
            when (command.provider) {
                SocialAuthProvider.GOOGLE -> oauthPort.buildAuthorizationUri(uriCommand)
                SocialAuthProvider.NAVER -> requireNaver().buildAuthorizationUri(uriCommand)
            }
        val issuedAt = OffsetDateTime.now(clock)
        val expiresAt = issuedAt.plus(properties.authorizationValidity)
        // 공급자에 보낼 비밀값의 검증 정보와 복귀 주소를 같은 로그인 시도에 저장한다.
        authorizationTransactions.create(
            OAuthAuthorizationInsertCommand(
                id = transactionId,
                provider = command.provider,
                stateDigest = generated.stateDigest,
                browserBindingDigest = generated.browserBindingDigest,
                nonceDigest = generated.nonceDigest,
                encryptedPkceVerifier = generated.encryptedPkceVerifier,
                returnTo = returnToPolicy.normalize(command.returnTo),
                returnOrigin = command.returnOrigin,
                issuedAt = issuedAt,
                expiresAt = expiresAt,
            ),
        )
        auditPort.record(AuthenticationAuditEvent.OAuthAuthorizationStarted(transactionId))
        return GoogleOAuthStartResult(transactionId, authorizationUri, generated.browserBinding, expiresAt)
    }

    /** 콜백을 선점하고 공급자 신원을 검증한 뒤 기존 회원의 완료 대기 또는 신규 가입 후보를 저장한다. */
    override fun complete(command: GoogleOAuthCallbackCommand): GoogleOAuthCallbackResult {
        // 네이버가 꺼진 서버는 콜백 시도를 찾기 전에 미설정으로 응답한다.
        if (command.provider == SocialAuthProvider.NAVER) requireNaver()
        val claimed =
            try {
                claim(command)
            } catch (exception: MateException) {
                throw MateException(exception.toOAuthPublicError())
            }
        // 시작 때 저장한 주소가 현재도 허용되는지 확인한 뒤 인증 처리를 진행한다.
        try {
            frontendOriginPolicy.validate(claimed.returnOrigin)
        } catch (exception: MateException) {
            failQuietly(claimed.transactionId)
            throw MateException(exception.toOAuthPublicError())
        }
        if (!command.providerError.isNullOrBlank()) {
            failQuietly(claimed.transactionId)
            return GoogleOAuthCallbackResult.Failed(
                AuthenticationErrorCode.OAUTH_AUTHORIZATION_DECLINED,
                claimed.returnOrigin,
                claimed.transactionId,
            )
        }
        val code = command.code?.takeIf { it.isNotBlank() }
        if (code == null) {
            failQuietly(claimed.transactionId)
            return GoogleOAuthCallbackResult.Failed(
                AuthenticationErrorCode.OAUTH_REQUEST_INVALID,
                claimed.returnOrigin,
                claimed.transactionId,
            )
        }

        return try {
            val verifier = oauthSecrets.decryptPkceVerifier(claimed.transactionId, claimed.encryptedPkceVerifier)
            val exchange = GoogleCodeExchangeCommand(code, verifier, claimed.expectedNonceDigest)
            val identity =
                when (command.provider) {
                    SocialAuthProvider.GOOGLE -> oauthPort.exchangeAndVerify(exchange)
                    SocialAuthProvider.NAVER -> requireNaver().exchangeAndVerify(exchange)
                }
            when (
                val outcome =
                    loginTransactions.complete(
                        claimed.transactionId,
                        identity,
                        command.provider,
                    )
            ) {
                is GoogleOAuthLoginTransactionOutcome.ExistingAccount -> {
                    GoogleOAuthCallbackResult.ExistingAccount(
                        accountId = outcome.accountId,
                        completionExpiresAt = outcome.completionExpiresAt,
                        returnTo = claimed.returnTo,
                        returnOrigin = claimed.returnOrigin,
                        flowId = claimed.transactionId,
                    )
                }

                is GoogleOAuthLoginTransactionOutcome.NewAccount ->
                    GoogleOAuthCallbackResult.NewAccount(
                        signupExpiresAt = outcome.expiresAt,
                        returnTo = claimed.returnTo,
                        returnOrigin = claimed.returnOrigin,
                        flowId = claimed.transactionId,
                    )

                GoogleOAuthLoginTransactionOutcome.VerifiedEmailRequired ->
                    GoogleOAuthCallbackResult.Failed(
                        AuthenticationErrorCode.SOCIAL_SIGNUP_VERIFIED_EMAIL_REQUIRED,
                        claimed.returnOrigin,
                        claimed.transactionId,
                    )

                GoogleOAuthLoginTransactionOutcome.SignupTicketConflict ->
                    GoogleOAuthCallbackResult.Failed(
                        AuthenticationErrorCode.OAUTH_CALLBACK_FAILED,
                        claimed.returnOrigin,
                        claimed.transactionId,
                    )

                GoogleOAuthLoginTransactionOutcome.AccountNotActive ->
                    GoogleOAuthCallbackResult.Failed(
                        AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE,
                        claimed.returnOrigin,
                        claimed.transactionId,
                    )
            }
        } catch (exception: MateException) {
            failQuietly(claimed.transactionId)
            GoogleOAuthCallbackResult.Failed(
                exception.toOAuthPublicError(),
                claimed.returnOrigin,
                claimed.transactionId,
            )
        } catch (exception: RuntimeException) {
            failQuietly(claimed.transactionId)
            auditPort.record(
                AuthenticationAuditEvent.OAuthCallbackFailed(
                    claimed.transactionId,
                    exception.javaClass.simpleName,
                ),
            )
            GoogleOAuthCallbackResult.Failed(
                AuthenticationErrorCode.OAUTH_CALLBACK_FAILED,
                claimed.returnOrigin,
                claimed.transactionId,
            )
        }
    }

    /** 공급자가 돌려준 state를 DB 조회용 해시로 만들고 로그인 시도의 검증·처리 시작을 요청한다. */
    private fun claim(command: GoogleOAuthCallbackCommand): ClaimedOAuthAuthorization {
        val state = command.state ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        return authorizationTransactions.claim(
            stateDigest = oauthSecrets.digestState(state),
            browserBindings = command.browserBinding,
            provider = command.provider,
        )
    }

    /** 네이버 연동 adapter는 mate.auth.naver.enabled=true일 때만 생긴다. 없으면 설정되지 않은 것이다. */
    private fun requireNaver(): NaverOAuthPort = naverPort ?: throw MateException(AuthenticationErrorCode.OAUTH_PROVIDER_NOT_CONFIGURED)

    /** callback 외부 실패가 원래 오류 응답을 가리지 않도록 terminal 전이를 best-effort로 끝낸다. */
    private fun failQuietly(transactionId: UUID) {
        runCatching { authorizationTransactions.fail(transactionId) }
            .onFailure { failure ->
                auditPort.record(
                    AuthenticationAuditEvent.OAuthCallbackFailed(
                        transactionId,
                        failure.javaClass.simpleName,
                    ),
                )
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
