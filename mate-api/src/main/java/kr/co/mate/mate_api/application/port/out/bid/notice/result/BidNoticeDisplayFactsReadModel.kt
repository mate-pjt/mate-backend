package kr.co.mate.mate_api.application.port.out.bid.notice.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType

/** 표시 상태 판정에 필요한 최소 공통 facts다. */
data class BidNoticeDisplayFactsReadModel(
    val bidNoticeId: Long,
    val bidType: BidType,
    val estimatedPrice: Long?,
    val vatAmount: Long?,
    val pureConstructionCost: Long?,
    val participationRegionCollectionFacts: BidNoticeSectionCollectionFacts,
    val licenseLimitCollectionFacts: BidNoticeSectionCollectionFacts,
    val baseAmountCollectionFacts: BidNoticeSectionCollectionFacts,
    val aValueCollectionFacts: BidNoticeSectionCollectionFacts,
)
