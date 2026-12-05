package kr.co.mate.mate_api.application.port.out.auth.oauth

import kr.co.mate.mate_api.global.exception.MateException
import java.net.URI

/** 네이버의 앱별 사용자 식별자를 검증하고 가입에 쓸 이메일을 함께 가져오는 외부 경계. 이메일로 기존 계정을 연결하지 않는다. */
interface NaverOAuthPort {
    /**
     * @param command 로그인 시도마다 새로 만든 state, nonce, S256 challenge
     * @return 등록한 콜백으로 돌아오는 네이버 인증 URL
     */
    fun buildAuthorizationUri(command: GoogleAuthorizationUriCommand): URI

    /**
     * @param command 이미 claim한 브라우저 시도의 code, PKCE verifier, 예상 nonce digest
     * @return 서명된 네이버 subject와 사용자가 제공에 동의한 이메일·이름·프로필 이미지. 동의하지 않은 항목은 null이다.
     * @throws MateException 토큰 교환, 신원 검증 또는 프로필 조회에 실패한 경우
     */
    fun exchangeAndVerify(command: GoogleCodeExchangeCommand): GoogleOAuthIdentity
}
