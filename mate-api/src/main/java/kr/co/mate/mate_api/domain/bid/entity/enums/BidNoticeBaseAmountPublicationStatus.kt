package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 공고별 기초금액이 나라장터에 공개됐는지 나타내는 상태다.
 */
enum class BidNoticeBaseAmountPublicationStatus {
    UNCHECKED,
    PUBLISHED,
    RECHECK_EXHAUSTED,
}
