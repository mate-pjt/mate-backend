package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 소셜 인증·브라우저 session 과정에서 외부에 노출할 수 있는 안정적인 오류 계약이다. */
enum class AuthenticationErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    ACCESS_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "ACCESS_TOKEN_INVALID", "유효하지 않은 access token입니다."),
    SESSION_REPLACED(HttpStatus.UNAUTHORIZED, "SESSION_REPLACED", "다른 로그인으로 교체된 session입니다."),
    SESSION_INVALID(HttpStatus.UNAUTHORIZED, "SESSION_INVALID", "유효하지 않은 로그인 session입니다."),
    INVALID_REQUEST_ORIGIN(HttpStatus.FORBIDDEN, "INVALID_REQUEST_ORIGIN", "허용되지 않은 인증 요청 origin입니다."),
    AUTHENTICATION_ACCOUNT_NOT_ACTIVE(
        HttpStatus.FORBIDDEN,
        "AUTHENTICATION_ACCOUNT_NOT_ACTIVE",
        "활성 상태가 아닌 계정입니다.",
    ),
    OAUTH_REQUEST_INVALID(HttpStatus.BAD_REQUEST, "OAUTH_REQUEST_INVALID", "유효하지 않은 소셜 로그인 요청입니다."),
    OAUTH_REQUEST_EXPIRED(HttpStatus.GONE, "OAUTH_REQUEST_EXPIRED", "소셜 로그인 요청이 만료되었습니다."),
    OAUTH_TOO_MANY_ATTEMPTS(
        HttpStatus.TOO_MANY_REQUESTS,
        "OAUTH_TOO_MANY_ATTEMPTS",
        "진행 중인 소셜 로그인 요청이 많습니다. 잠시 후 다시 시도해 주세요.",
    ),
    OAUTH_AUTHORIZATION_DECLINED(
        HttpStatus.UNAUTHORIZED,
        "OAUTH_AUTHORIZATION_DECLINED",
        "소셜 로그인이 취소되었거나 승인되지 않았습니다.",
    ),
    OAUTH_PROVIDER_UNAVAILABLE(
        HttpStatus.SERVICE_UNAVAILABLE,
        "OAUTH_PROVIDER_UNAVAILABLE",
        "소셜 로그인 제공자에 일시적으로 연결할 수 없습니다.",
    ),
    OAUTH_PROVIDER_NOT_CONFIGURED(
        HttpStatus.SERVICE_UNAVAILABLE,
        "OAUTH_PROVIDER_NOT_CONFIGURED",
        "이 소셜 로그인은 아직 설정되지 않았습니다.",
    ),
    OAUTH_ID_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "OAUTH_ID_TOKEN_INVALID", "소셜 로그인 응답을 확인할 수 없습니다."),
    OAUTH_CALLBACK_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "OAUTH_CALLBACK_FAILED", "소셜 로그인을 완료하지 못했습니다."),
    SOCIAL_SIGNUP_INVALID(HttpStatus.BAD_REQUEST, "SOCIAL_SIGNUP_INVALID", "유효하지 않은 소셜 가입 요청입니다."),
    SOCIAL_SIGNUP_EXPIRED(HttpStatus.GONE, "SOCIAL_SIGNUP_EXPIRED", "소셜 가입 요청이 만료되었습니다."),
    SOCIAL_SIGNUP_VERIFIED_EMAIL_REQUIRED(
        HttpStatus.UNPROCESSABLE_ENTITY,
        "SOCIAL_SIGNUP_VERIFIED_EMAIL_REQUIRED",
        "소셜 계정에서 확인된 이메일이 있어야 가입할 수 있습니다. 이메일 제공에 동의했는지 확인해 주세요.",
    ),
    SOCIAL_SIGNUP_AGREEMENT_MISMATCH(
        HttpStatus.CONFLICT,
        "SOCIAL_SIGNUP_AGREEMENT_MISMATCH",
        "현재 필수 약관에 모두 동의해야 합니다.",
    ),
    SOCIAL_IDENTITY_ALREADY_REGISTERED(
        HttpStatus.CONFLICT,
        "SOCIAL_IDENTITY_ALREADY_REGISTERED",
        "이미 가입된 소셜 계정입니다.",
    ),
}
