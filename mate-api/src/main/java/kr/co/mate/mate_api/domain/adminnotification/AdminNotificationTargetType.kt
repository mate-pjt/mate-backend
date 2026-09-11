package kr.co.mate.mate_api.domain.adminnotification

/** 확정 명단을 처음 복사할 때만 적용하는 대상 선택 방식이다. */
enum class AdminNotificationTargetType {
    ALL_ACTIVE_ACCOUNTS,
    COMPANY_ACTIVE_MEMBERS,
    ACCOUNT,
}
