package kr.co.mate.mate_api.domain.adminnotification

/** 확정 계정의 처리 상태다. DELIVERED는 개인 알림이 저장됐다는 뜻이며 읽음이나 접속 여부와 무관하다. */
enum class AdminNotificationRecipientStatus {
    PENDING,
    PROCESSING,
    RETRY_WAIT,
    DELIVERED,
    FAILED,
}
