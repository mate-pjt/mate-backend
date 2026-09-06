package kr.co.mate.mate_api.domain.biddeadlinereminder

/** 달력 날짜가 아닌 고정 길이의 일·시간·분으로 마감까지의 간격을 표시한다. */
enum class BidDeadlineReminderUnit(
    val minutes: Int,
) {
    DAY(1440),
    HOUR(60),
    MINUTE(1),
}
