package kr.co.mate.mate_api.domain.auth.enums

/** 브라우저에서 시작한 OAuth 요청이 callback으로 한 번만 처리되는 수명주기다. */
enum class OAuthAuthorizationStatus {
    PENDING,
    CLAIMED,
    COMPLETED,
    FAILED,
}
