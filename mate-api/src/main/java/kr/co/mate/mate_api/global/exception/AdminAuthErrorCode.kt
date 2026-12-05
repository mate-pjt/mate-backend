package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 관리자 화면 Google 로그인에서 화면이 구분해 안내해야 하는 오류다. code는 관리자 화면이 그대로 비교하는 값이다. */
enum class AdminAuthErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "ADMIN_ACCESS_DENIED", "관리자 화면을 쓸 수 있는 계정이 아닙니다."),
    LOGIN_NOT_CONFIGURED(HttpStatus.NOT_FOUND, "ADMIN_LOGIN_NOT_CONFIGURED", "이 서버에는 관리자 로그인이 설정되어 있지 않습니다."),
}
