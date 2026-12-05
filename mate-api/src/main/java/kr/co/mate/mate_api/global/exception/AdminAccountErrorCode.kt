package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 관리자 계정 관리에서 화면이 구분해 안내해야 하는 오류다. code는 관리자 화면이 그대로 비교하는 값이다. */
enum class AdminAccountErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    EMAIL_DUPLICATED(HttpStatus.CONFLICT, "ADMIN_ACCOUNT_EMAIL_DUPLICATED", "이미 등록된 관리자 이메일입니다."),
}
