package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 관리자 로그인에서 화면이 구분해 안내해야 하는 오류다. code는 관리자 화면이 그대로 비교하는 값이다. */
enum class AdminAuthErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "ADMIN_LOGIN_FAILED", "아이디 또는 비밀번호가 맞지 않습니다. 여러 번 틀리면 잠시 로그인이 제한됩니다."),
    PASSWORD_CHANGE_REQUIRED(HttpStatus.FORBIDDEN, "ADMIN_PASSWORD_CHANGE_REQUIRED", "임시 비밀번호입니다. 새 비밀번호를 정해주세요."),
    TEMPORARY_PASSWORD_EXPIRED(HttpStatus.UNAUTHORIZED, "ADMIN_TEMPORARY_PASSWORD_EXPIRED", "임시 비밀번호가 만료되었습니다. 최고 관리자에게 다시 요청해주세요."),
    LOGIN_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "ADMIN_LOGIN_RATE_LIMITED", "로그인 시도가 너무 많습니다. 잠시 후 다시 시도해주세요."),
    CURRENT_PASSWORD_MISMATCH(
        HttpStatus.BAD_REQUEST,
        "ADMIN_CURRENT_PASSWORD_MISMATCH",
        "지금 비밀번호가 맞지 않습니다. 여러 번 틀리면 잠시 로그인이 제한됩니다.",
    ),
    PASSWORD_POLICY_VIOLATION(HttpStatus.BAD_REQUEST, "ADMIN_PASSWORD_POLICY_VIOLATION", "새 비밀번호가 규칙에 맞지 않습니다."),
}
