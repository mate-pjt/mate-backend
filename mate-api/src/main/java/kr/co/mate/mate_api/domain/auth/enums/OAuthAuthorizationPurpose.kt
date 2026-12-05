package kr.co.mate.mate_api.domain.auth.enums

/**
 * Google 로그인 시도가 어느 화면의 로그인인지 뜻한다.
 *
 * USER_LOGIN은 서비스 사용자 로그인, ADMIN_LOGIN은 관리자 화면 로그인이다.
 * 콜백은 자기 목적의 시도만 처리하므로 관리자 로그인 시도로 사용자 세션을 받거나 그 반대가 될 수 없다.
 */
enum class OAuthAuthorizationPurpose {
    USER_LOGIN,
    ADMIN_LOGIN,
}
