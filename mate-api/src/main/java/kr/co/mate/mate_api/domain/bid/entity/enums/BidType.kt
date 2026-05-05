package kr.co.mate.mate_api.domain.bid.entity.enums

enum class BidType(
    val description: String,
) {
    CONSTRUCTION("공사"),
    SERVICE("용역"),
    GOODS("물품"),
}
