package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 관리자 계정 관리에서 화면이 구분해 안내해야 하는 오류다. code는 관리자 화면이 그대로 비교하는 값이다. */
enum class AdminAccountErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    NOT_FOUND(HttpStatus.NOT_FOUND, "ADMIN_ACCOUNT_NOT_FOUND", "관리자 계정을 찾을 수 없습니다."),
    EMAIL_DUPLICATED(HttpStatus.CONFLICT, "ADMIN_ACCOUNT_EMAIL_DUPLICATED", "이미 등록된 관리자 이메일입니다."),
    LAST_SUPER_ADMIN(HttpStatus.CONFLICT, "ADMIN_ACCOUNT_LAST_SUPER_ADMIN", "사용 중인 최고 관리자가 한 명 이상 남아 있어야 합니다."),
}
