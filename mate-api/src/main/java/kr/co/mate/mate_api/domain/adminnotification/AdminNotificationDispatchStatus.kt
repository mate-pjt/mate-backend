package kr.co.mate.mate_api.domain.adminnotification

/** ACCEPTED는 명단 접수이며 완료가 아니다. 재시도 대기와 유효 처리권이 남으면 PROCESSING이다. */
enum class AdminNotificationDispatchStatus {
    ACCEPTED,
    PROCESSING,
    COMPLETED,
    PARTIALLY_FAILED,
    FAILED,
}
