package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 조달업체 보고서 업로드가 외부에 제공하는 안전한 오류 계약이다. */
enum class ProcurementCompanyReportErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "PROCUREMENT_REPORT_INVALID_REQUEST", "보고서 업로드 요청이 올바르지 않습니다."),
    INVALID_REPORT_FORMAT(HttpStatus.BAD_REQUEST, "PROCUREMENT_REPORT_INVALID_FORMAT", "보고서 형식이 올바르지 않습니다."),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "PROCUREMENT_REPORT_IDEMPOTENCY_CONFLICT", "같은 멱등 키로 다른 보고서를 처리할 수 없습니다."),
    SNAPSHOT_STATE_CONFLICT(HttpStatus.CONFLICT, "PROCUREMENT_REPORT_STATE_CONFLICT", "보고서 snapshot 상태가 변경되어 처리할 수 없습니다."),
    LIMIT_EXCEEDED(HttpStatus.PAYLOAD_TOO_LARGE, "PROCUREMENT_REPORT_LIMIT_EXCEEDED", "보고서 처리 허용 크기를 초과했습니다."),
}
