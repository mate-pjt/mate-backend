package kr.co.mate.mate_api.application.port.input.bid.relatednotice

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Money
import java.time.LocalDateTime

/** 관련 최근공고를 선별할 때 실제로 적용한 정확 일치 기준이다. */
enum class RelatedBidNoticeRelationType {
    INDUSTRY,
    DETAILED_ITEM,
    ITEM_CLASSIFICATION,
}

/** 같은 업종·품목 최근공고의 count 없는 Slice 결과다. */
data class RelatedBidNoticeResult(
    val relationType: RelatedBidNoticeRelationType?,
    val items: List<Item>,
    val page: Int,
    val size: Int,
    val hasNext: Boolean,
) {
    /** 관련 공고 카드와 상세 이동에 필요한 target 분류 identity를 함께 제공한다. */
    data class Item(
        val bidNoticeId: Long,
        val bidClsfcNo: String?,
        val knownClassificationCount: Int,
        val noticeName: String,
        val bidType: BidType,
        val participationRegionDisplayName: String?,
        val noticePublishedAt: LocalDateTime?,
        val projectAmount: Money?,
        val projectAmountAvailability: BidNoticeValueAvailability,
    )
}
