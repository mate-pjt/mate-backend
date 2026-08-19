package kr.co.mate.mate_api.application.port.out.bid.classification

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 활성 공고의 현재 분류 catalog를 조회하는 output port다. */
fun interface BidNoticeClassificationCatalogQueryPort {
    /** 활성 공고가 있으면 분류가 없어도 빈 catalog를 반환하고, 공고가 없을 때만 null을 반환한다. */
    fun findByBidNoticeId(bidNoticeId: Long): BidNoticeClassificationCatalogReadModel?
}

/** Persistence가 조회한 공고 유형과 현재 활성 분류의 최초 관찰 근거다. */
data class BidNoticeClassificationCatalogReadModel(
    val bidNoticeId: Long,
    val businessType: BidType,
    val items: List<Item>,
) {
    /** 한 분류가 현재 활성 projection에서 처음 정상 관찰된 시각이다. */
    data class Item(
        val bidClsfcNo: String,
        val observedAt: OffsetDateTime,
    )
}
