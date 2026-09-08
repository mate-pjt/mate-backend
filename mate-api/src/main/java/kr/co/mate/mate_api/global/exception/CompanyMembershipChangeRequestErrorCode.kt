package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 기존 구성원 변경 요청의 부재·상충·무효·직접 경로 구분을 제공한다. */
enum class CompanyMembershipChangeRequestErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    CHANGE_REQUEST_NOT_FOUND(HttpStatus.NOT_FOUND, "CMC001", "구성원 변경 요청을 찾을 수 없습니다."),
    CHANGE_REQUEST_STATE_CONFLICT(HttpStatus.CONFLICT, "CMC002", "구성원 변경 요청 상태가 충돌합니다."),
    STALE_CHANGE_REQUEST_VERSION(HttpStatus.CONFLICT, "CMC003", "구성원 변경 요청이 이미 변경되었습니다."),
    PENDING_CHANGE_REQUEST_CONFLICT(HttpStatus.CONFLICT, "CMC004", "다른 내용의 변경 요청이 대기 중입니다. 명시적으로 취소해 주세요."),
    REQUEST_KEY_CONFLICT(HttpStatus.CONFLICT, "CMC005", "같은 요청 key에 다른 내용을 사용할 수 없습니다."),
    CHANGE_REQUEST_INVALIDATED(HttpStatus.CONFLICT, "CMC006", "대상 상태가 달라져 변경 요청을 적용할 수 없습니다."),
    CHANGE_REQUEST_NOT_REQUIRED(HttpStatus.CONFLICT, "CMC007", "본인 동의 요청 없이 기존 직접 변경 경로로 처리할 수 있습니다."),
}
