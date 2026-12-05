package kr.co.mate.mate_api.application.service.adminauth

import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginResult
import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginUseCase
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartResult
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleAuthorizationUriCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.application.service.auth.oauth.InternalReturnToPolicy
import kr.co.mate.mate_api.application.service.auth.oauth.OAuthAuthorizationTransactionService
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationPurpose
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.config.properties.GoogleOAuthProperties
import kr.co.mate.mate_api.global.exception.AdminAuthErrorCode
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.net.URI
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/**
 * 관리자 Google 로그인을 처리한다. 사용자 로그인과 같은 시도 표·비밀값 생성·Google 검증을 쓰되,
 * 시도에는 ADMIN_LOGIN 목적과 관리자 콜백 주소를 쓰고 성공하면 사용자 세션 대신 관리자 세션을 발급한다.
 *
 * Google 호출은 DB 거래 밖에서 하고, 시도 처리 시작·실패와 "세션 발급 + 시도 완료"만 각각 짧은 거래로 확정한다.
 */
@Service
class AdminLoginService(
    private val oauthPort: GoogleOAuthPort,
    private val oauthSecrets: OAuthSecretPort,
    private val authorizations: OAuthAuthorizationTransactionService,
    private val completion: AdminLoginCompletionService,
    private val returnToPolicy: InternalReturnToPolicy,
    private val googleProperties: GoogleOAuthProperties,
    private val properties: AdminAuthProperties,
    private val clock: Clock,
) : AdminLoginUseCase {
    override fun start(returnTo: String?): GoogleOAuthStartResult {
        val redirectUri = configuredRedirectUri()
        val transactionId = UUID.randomUUID()
        val generated = oauthSecrets.generateAuthorizationSecrets(transactionId)
        val authorizationUri =
            oauthPort.buildAuthorizationUri(
                GoogleAuthorizationUriCommand(generated.state, generated.nonce, generated.pkceChallenge, redirectUri),
            )
        val issuedAt = OffsetDateTime.now(clock)
        val expiresAt = issuedAt.plus(googleProperties.authorizationValidity)
        // 관리자 로그인 시도로 저장해 사용자 로그인 콜백이 이 시도를 처리하지 못하게 한다.
        authorizations.create(
            OAuthAuthorizationInsertCommand(
                id = transactionId,
                provider = SocialAuthProvider.GOOGLE,
                stateDigest = generated.stateDigest,
                browserBindingDigest = generated.browserBindingDigest,
                nonceDigest = generated.nonceDigest,
                encryptedPkceVerifier = generated.encryptedPkceVerifier,
                returnTo = returnToPolicy.normalize(returnTo, ADMIN_HOME),
                returnOrigin = requireNotNull(properties.adminOrigin),
                issuedAt = issuedAt,
                expiresAt = expiresAt,
                purpose = OAuthAuthorizationPurpose.ADMIN_LOGIN,
            ),
        )
        return GoogleOAuthStartResult(transactionId, authorizationUri, generated.browserBinding, expiresAt)
    }

    override fun complete(command: GoogleOAuthCallbackCommand): AdminLoginResult {
        val redirectUri = configuredRedirectUri()
        // 같은 브라우저가 시작한 대기 중 관리자 시도인지 확인하고 처리 중으로 바꾼다. 여기서 실패하면 끝낼 시도가 없다.
        val claimed =
            try {
                val state = command.state ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
                authorizations.claim(oauthSecrets.digestState(state), command.browserBinding, OAuthAuthorizationPurpose.ADMIN_LOGIN)
            } catch (exception: MateException) {
                return AdminLoginResult.Failed(exception.toPublicError())
            } catch (exception: RuntimeException) {
                // DB 오류 등 예상 못 한 실패도 로그인 화면 이동 약속을 지킨다. 예외 메시지는 남기지 않는다.
                log.warn("관리자 Google 로그인 시도 확인 실패: {}", exception.javaClass.name)
                return AdminLoginResult.Failed(AuthenticationErrorCode.OAUTH_CALLBACK_FAILED)
            }
        if (!command.providerError.isNullOrBlank()) {
            return fail(claimed.transactionId, AuthenticationErrorCode.OAUTH_AUTHORIZATION_DECLINED)
        }
        val code =
            command.code?.takeIf { it.isNotBlank() }
                ?: return fail(claimed.transactionId, AuthenticationErrorCode.OAUTH_REQUEST_INVALID)

        return try {
            // 시작 때와 같은 관리자 콜백 주소로 code를 교환하고 ID token을 검증한다.
            val verifier = oauthSecrets.decryptPkceVerifier(claimed.transactionId, claimed.encryptedPkceVerifier)
            val identity = oauthPort.exchangeAndVerify(GoogleCodeExchangeCommand(code, verifier, claimed.expectedNonceDigest, redirectUri))
            val email =
                identity.verifiedEmail
                    ?: return fail(claimed.transactionId, AuthenticationErrorCode.SOCIAL_SIGNUP_VERIFIED_EMAIL_REQUIRED)
            // 확인된 이메일이 사용 중인 관리자 계정일 때만 세션을 만든다. 이메일은 결과나 로그에 남기지 않는다.
            val session =
                completion.complete(claimed.transactionId, email.value)
                    ?: return fail(claimed.transactionId, AdminAuthErrorCode.ACCESS_DENIED)
            AdminLoginResult.LoggedIn(session.token, session.expiresAt, claimed.returnTo)
        } catch (exception: MateException) {
            fail(claimed.transactionId, exception.toPublicError())
        } catch (exception: RuntimeException) {
            // 예외 메시지에 이메일·토큰이 섞일 수 있어 종류만 남긴다.
            log.warn("관리자 Google 로그인 콜백 처리 실패: {}", exception.javaClass.name)
            fail(claimed.transactionId, AuthenticationErrorCode.OAUTH_CALLBACK_FAILED)
        }
    }

    /** 관리자 콜백 주소가 설정된 서버에서만 관리자 로그인을 진행한다. */
    private fun configuredRedirectUri(): URI = properties.googleRedirectUri ?: throw MateException(AdminAuthErrorCode.LOGIN_NOT_CONFIGURED)

    /** 처리 중인 시도를 다시 쓸 수 없게 끝내고 화면에 보여 줄 오류를 돌려준다. 끝내기가 실패해도 원래 오류를 가리지 않는다. */
    private fun fail(
        transactionId: UUID,
        errorCode: ErrorCode,
    ): AdminLoginResult.Failed {
        runCatching { authorizations.fail(transactionId) }
        return AdminLoginResult.Failed(errorCode)
    }

    /** 화면에 알려도 되는 OAuth 오류만 그대로 두고, 나머지는 하나의 실패 코드로 줄인다. */
    private fun MateException.toPublicError(): ErrorCode =
        errorCode.takeIf { it in PUBLIC_ERRORS } ?: AuthenticationErrorCode.OAUTH_CALLBACK_FAILED

    private companion object {
        val log = LoggerFactory.getLogger(AdminLoginService::class.java)

        const val ADMIN_HOME = "/"
        val PUBLIC_ERRORS: Set<ErrorCode> =
            setOf(
                AuthenticationErrorCode.OAUTH_REQUEST_INVALID,
                AuthenticationErrorCode.OAUTH_REQUEST_EXPIRED,
                AuthenticationErrorCode.OAUTH_AUTHORIZATION_DECLINED,
                AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE,
            )
    }
}
