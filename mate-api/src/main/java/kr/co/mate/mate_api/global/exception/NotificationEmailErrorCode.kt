package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 알림 수신 이메일 설정과 대체 이메일 인증의 안정적인 공개 오류 계약이다. */
enum class NotificationEmailErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    ALTERNATE_EMAIL_REQUIRED(HttpStatus.CONFLICT, "NE001", "인증된 다른 이메일이 필요합니다."),
    ALTERNATE_EMAIL_SAME_AS_SIGNUP(HttpStatus.BAD_REQUEST, "NE002", "가입 이메일과 다른 이메일을 입력해 주세요."),
    VERIFICATION_RESEND_TOO_SOON(HttpStatus.TOO_MANY_REQUESTS, "NE003", "잠시 후 인증번호를 다시 요청해 주세요."),
    VERIFICATION_INVALID(HttpStatus.BAD_REQUEST, "NE004", "이메일 인증 요청 또는 인증번호가 올바르지 않습니다."),
    VERIFICATION_EXPIRED(HttpStatus.GONE, "NE005", "이메일 인증번호가 만료되었습니다."),
    VERIFICATION_ATTEMPTS_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "NE006", "인증번호 입력 횟수를 초과했습니다."),
}
