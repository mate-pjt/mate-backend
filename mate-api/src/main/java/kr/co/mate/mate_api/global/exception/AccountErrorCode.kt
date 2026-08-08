package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

enum class AccountErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVALID_STATUS_TRANSITION(
        HttpStatus.CONFLICT,
        "AC001",
        "허용되지 않는 계정 상태 변경입니다.",
    ),
    ACCOUNT_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "AC002",
        "계정을 찾을 수 없습니다.",
    ),
    ACCOUNT_NOT_ACTIVE(
        HttpStatus.CONFLICT,
        "AC003",
        "활성 상태의 계정만 회사 기능을 사용할 수 있습니다.",
    ),
}
