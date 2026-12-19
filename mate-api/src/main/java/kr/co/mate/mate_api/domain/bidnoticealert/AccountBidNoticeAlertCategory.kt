package kr.co.mate.mate_api.domain.bidnoticealert

/**
 * 활성 등록 공고를 한 분류에만 배정한다.
 * 여러 조건이 겹치면 `RESULT_COMPLETED > CANCELLED > CLOSED > CORRECTED > GENERAL` 순서로 우선하며 enum 선언 순서는 우선순위가 아니다.
 */
enum class AccountBidNoticeAlertCategory {
    GENERAL,
    CORRECTED,
    CLOSED,
    RESULT_COMPLETED,
    CANCELLED,
}
