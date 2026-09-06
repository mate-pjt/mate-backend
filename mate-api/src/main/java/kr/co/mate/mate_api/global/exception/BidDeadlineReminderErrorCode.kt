package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 마감 알림 규칙의 간격, 존재 여부와 동시 변경 실패를 구분한다. */
enum class BidDeadlineReminderErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVALID_INTERVAL(HttpStatus.BAD_REQUEST, "BDR001", "마감 알림 간격이 올바르지 않습니다."),
    RULE_NOT_FOUND(HttpStatus.NOT_FOUND, "BDR002", "마감 알림 규칙을 찾을 수 없습니다."),
    DUPLICATE_INTERVAL(HttpStatus.CONFLICT, "BDR003", "같은 간격의 활성 마감 알림 규칙이 있습니다."),
    REVISION_CONFLICT(HttpStatus.CONFLICT, "BDR004", "마감 알림 규칙이 변경되었습니다. 다시 조회해 주세요."),
}
