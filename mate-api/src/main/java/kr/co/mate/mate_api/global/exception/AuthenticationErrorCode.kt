package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 고객 이메일 인증 과정의 외부 오류 계약이다. */
enum class AuthenticationErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT, "EMAIL_ALREADY_REGISTERED", "이미 가입된 이메일입니다."),
    EMAIL_VERIFICATION_RATE_LIMITED(
        HttpStatus.TOO_MANY_REQUESTS,
        "EMAIL_VERIFICATION_RATE_LIMITED",
        "이메일 인증 요청이 제한되었습니다.",
    ),
    EMAIL_DELIVERY_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_DELIVERY_FAILED", "인증 이메일을 발송하지 못했습니다."),
    VERIFICATION_INVALID(HttpStatus.BAD_REQUEST, "VERIFICATION_INVALID", "유효하지 않은 이메일 인증 요청입니다."),
    VERIFICATION_EXPIRED(HttpStatus.GONE, "VERIFICATION_EXPIRED", "이메일 인증번호가 만료되었습니다."),
    VERIFICATION_LOCKED(HttpStatus.TOO_MANY_REQUESTS, "VERIFICATION_LOCKED", "이메일 인증번호 확인이 잠겼습니다."),
    VERIFICATION_ALREADY_COMPLETED(
        HttpStatus.CONFLICT,
        "VERIFICATION_ALREADY_COMPLETED",
        "이미 완료되거나 대체된 이메일 인증입니다.",
    ),
    SIGNUP_GRANT_INVALID(HttpStatus.BAD_REQUEST, "SIGNUP_GRANT_INVALID", "유효하지 않은 가입 권한입니다."),
    SIGNUP_GRANT_EXPIRED(HttpStatus.GONE, "SIGNUP_GRANT_EXPIRED", "가입 권한이 만료되었습니다."),
    INVALID_LOGIN_CREDENTIALS(HttpStatus.UNAUTHORIZED, "INVALID_LOGIN_CREDENTIALS", "이메일 또는 비밀번호가 올바르지 않습니다."),
    LOGIN_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_RATE_LIMITED", "로그인 시도가 제한되었습니다."),
    ACCESS_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "ACCESS_TOKEN_INVALID", "유효하지 않은 access token입니다."),
    SESSION_REPLACED(HttpStatus.UNAUTHORIZED, "SESSION_REPLACED", "다른 로그인으로 교체된 session입니다."),
    SESSION_INVALID(HttpStatus.UNAUTHORIZED, "SESSION_INVALID", "유효하지 않은 로그인 session입니다."),
    INVALID_REQUEST_ORIGIN(HttpStatus.FORBIDDEN, "INVALID_REQUEST_ORIGIN", "허용되지 않은 인증 요청 origin입니다."),
    AUTHENTICATION_ACCOUNT_NOT_ACTIVE(
        HttpStatus.FORBIDDEN,
        "AUTHENTICATION_ACCOUNT_NOT_ACTIVE",
        "활성 상태가 아닌 계정입니다.",
    ),
}
