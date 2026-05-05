package kr.co.mate.mate_api.domain.bid.entity.enums

enum class BidNoticeStatus(
    val description: String,
) {
    NORMAL("일반"),
    MODIFIED("변경"),
    CANCELLED("취소"),
    REBID("재입찰"),
}
