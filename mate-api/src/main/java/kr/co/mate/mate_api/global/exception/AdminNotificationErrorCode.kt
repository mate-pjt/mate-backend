package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 관리자 안내의 업무 실패다. 메시지에는 작성 내용·검색어·인증값을 포함하지 않는다. */
enum class AdminNotificationErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "ADN001", "알림 입력이 유효하지 않습니다."),
    TEMPLATE_NOT_FOUND(HttpStatus.NOT_FOUND, "ADN002", "알림 템플릿을 찾을 수 없습니다."),
    TEMPLATE_DISABLED(HttpStatus.CONFLICT, "ADN003", "비활성 알림 템플릿입니다."),
    REVISION_CONFLICT(HttpStatus.CONFLICT, "ADN004", "변경된 정보를 다시 확인해 주세요."),
    TARGET_NOT_FOUND(HttpStatus.NOT_FOUND, "ADN005", "선택할 수 없는 알림 대상입니다."),
    EMPTY_RECIPIENTS(HttpStatus.CONFLICT, "ADN006", "확정할 알림 대상이 없습니다."),
    REQUEST_KEY_CONFLICT(HttpStatus.CONFLICT, "ADN007", "같은 요청 키에 다른 입력을 사용할 수 없습니다."),
    DISPATCH_NOT_FOUND(HttpStatus.NOT_FOUND, "ADN008", "알림 발송을 찾을 수 없습니다."),
    RETRY_NOT_ALLOWED(HttpStatus.CONFLICT, "ADN009", "실패 대상 재처리를 시작할 수 없습니다."),
}
