package kr.co.mate.mate_api.domain.bid.entity.enums

/** 운영자가 요청한 기초금액/A 일회성 수집의 현재 처리 상태다. */
enum class BidNoticeBaseAmountManualCollectionStatus {
    PENDING,
    PROCESSING,
    SUCCEEDED,
    NO_DATA,
    FAILED,
}
