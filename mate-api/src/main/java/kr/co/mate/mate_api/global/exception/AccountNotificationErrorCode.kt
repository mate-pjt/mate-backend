package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

enum class AccountNotificationErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    NOTIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "AN001", "알림을 찾을 수 없습니다."),
}
