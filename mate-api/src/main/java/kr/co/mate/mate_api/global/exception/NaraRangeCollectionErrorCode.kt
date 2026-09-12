package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 관리자 요청의 복구 분기는 data 없이 공개 code만으로도 구별할 수 있다. */
enum class NaraRangeCollectionErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "NRC001", "2000~9998년 서울 날짜의 과거 분 단위 범위(최대 31일), 그룹 및 요청 값을 확인해 주세요."),
    LIMIT_EXCEEDED(HttpStatus.BAD_REQUEST, "NRC002", "판단할 구간 또는 근거가 너무 많습니다. 기간이나 업무 대상을 좁혀 주세요."),
    DISABLED(HttpStatus.CONFLICT, "NRC003", "범위 수집 요청 기능이 비활성화되어 있습니다."),
    PREVIEW_EXPIRED(HttpStatus.CONFLICT, "NRC004", "미리보기 확인 시간이 지났거나 올바르지 않습니다. 다시 확인해 주세요."),
    STALE_PLAN(HttpStatus.CONFLICT, "NRC005", "선택 또는 실행 가능 상태가 바뀌었습니다. 미리보기를 다시 확인해 주세요."),
    REQUEST_KEY_CONFLICT(HttpStatus.CONFLICT, "NRC006", "같은 요청 키로 다른 내용을 접수할 수 없습니다."),
    NO_EXECUTABLE_TARGETS(HttpStatus.CONFLICT, "NRC007", "진행 예약 또는 재시도 제한으로 실행할 대상이 없습니다. 미리보기의 사유를 확인해 주세요."),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "NRC008", "현재 요청 주체의 신규 접수 또는 활성 요청 한도를 초과했습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "NRC009", "커밋된 범위 수집 요청을 찾을 수 없습니다. 전송 중인 최초 접수의 실패 확정을 뜻하지 않습니다."),
    INVALID_HISTORY(HttpStatus.CONFLICT, "NRC010", "저장된 범위 정책 근거를 안전하게 판정할 수 없습니다. 운영 확인이 필요합니다."),
    CLAIM_CONFLICT(HttpStatus.CONFLICT, "NRC011", "준비된 시도 또는 논리 작업자 정보가 일치하지 않습니다. 기존 시도 정보를 확인해 주세요."),
    QUEUE_DEADLINE_EXCEEDED(HttpStatus.CONFLICT, "NRC012", "고정된 실행 대기 기한이 지났습니다. 새 처리권을 발급하지 않으며 운영 확인이 필요합니다."),
    RENEWAL_CONFLICT(HttpStatus.CONFLICT, "NRC013", "마지막 갱신 또는 다음 순서가 아닙니다. 오래된 응답 복원 미지원이며 실행 실패 확정을 뜻하지 않습니다."),
    LEASE_NOT_RENEWABLE(HttpStatus.CONFLICT, "NRC014", "현재 처리권이 만료·해제되었거나 정책이 재개되어 갱신할 수 없습니다."),
    WRITE_FENCED(HttpStatus.CONFLICT, "NRC015", "현재 작업자의 저장 권한을 확인할 수 없습니다. 새 쓰기를 하지 않으며 원천 실패 확정을 뜻하지 않습니다."),
    INVALID_WRITE_TRANSACTION(HttpStatus.CONFLICT, "NRC016", "같은 읽기-쓰기 transaction의 저장 검산 경계가 아닙니다. 운영 확인이 필요합니다."),
}
