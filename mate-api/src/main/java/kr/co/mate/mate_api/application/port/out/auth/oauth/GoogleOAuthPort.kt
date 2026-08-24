package kr.co.mate.mate_api.application.port.out.auth.oauth

import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import java.net.URI

/** Google authorization URL 생성과 code·ID token 검증을 외부 연동 경계로 분리한다. */
interface GoogleOAuthPort {
    /** state, nonce, PKCE challenge와 고정 callback을 Google authorization URL로 만든다. */
    fun buildAuthorizationUri(command: GoogleAuthorizationUriCommand): URI

    /** code를 PKCE verifier로 교환하고 서명·issuer·audience·만료·nonce가 검증된 identity를 반환한다. */
    fun exchangeAndVerify(command: GoogleCodeExchangeCommand): GoogleOAuthIdentity
}

/** Google authorization endpoint에 전달할 검증 가능한 공개 매개변수다. */
class GoogleAuthorizationUriCommand(
    val state: String,
    val nonce: String,
    val pkceChallenge: String,
) {
    /** state와 nonce를 문자열 출력에서 숨긴다. */
    override fun toString(): String = "GoogleAuthorizationUriCommand([REDACTED])"
}

/** callback code 교환에만 잠시 필요한 secret과 저장된 nonce 검증값이다. */
class GoogleCodeExchangeCommand(
    val code: String,
    val pkceVerifier: String,
    val expectedNonceDigest: String,
) {
    /** code, verifier와 nonce digest가 로그에 노출되지 않게 한다. */
    override fun toString(): String = "GoogleCodeExchangeCommand([REDACTED])"
}

/** Google ID token 검증을 통과한 변경 불변 subject와 선택 프로필이다. */
data class GoogleOAuthIdentity(
    val subject: SocialSubject,
    val verifiedEmail: Email?,
    val suggestedName: String?,
    val profileImageUrl: String?,
) {
    /** 외부 provider의 식별자와 프로필 개인정보가 문자열 출력에 노출되지 않게 한다. */
    override fun toString(): String = "GoogleOAuthIdentity([REDACTED])"
}
