package kr.co.mate.mate_api.application.port.out.auth.oauth

import java.util.UUID

/** OAuth 요청 secret을 생성·검증하고 callback 전까지 PKCE verifier를 암호화하는 경계다. */
interface OAuthSecretPort {
    /** 한 OAuth 요청에 필요한 state, browser binding, nonce와 PKCE 값을 함께 생성한다. */
    fun generateAuthorizationSecrets(transactionId: UUID): GeneratedOAuthAuthorizationSecrets

    /** callback state 원문을 DB 조회용 검증값으로 바꾼다. */
    fun digestState(value: String): String

    /** 브라우저 바인딩 cookie 원문을 비교용 검증값으로 바꾼다. */
    fun digestBrowserBinding(value: String): String

    /** ID token nonce claim을 저장된 nonce와 비교할 검증값으로 바꾼다. */
    fun digestNonce(value: String): String

    /** 저장된 두 OAuth digest를 일정한 시간으로 비교한다. */
    fun matchesDigest(
        submitted: String,
        expected: String,
    ): Boolean

    /** claim과 함께 DB에서 제거한 PKCE verifier를 callback code 교환 동안만 복원한다. */
    fun decryptPkceVerifier(
        transactionId: UUID,
        encrypted: String,
    ): String
}

/** OAuth 시작 응답과 DB 저장 사이에서만 원문 secret을 보유한다. */
class GeneratedOAuthAuthorizationSecrets(
    val state: String,
    val stateDigest: String,
    val browserBinding: String,
    val browserBindingDigest: String,
    val nonce: String,
    val nonceDigest: String,
    val pkceChallenge: String,
    val encryptedPkceVerifier: String,
) {
    /** 모든 OAuth secret과 검증값이 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String = "GeneratedOAuthAuthorizationSecrets([REDACTED])"
}
