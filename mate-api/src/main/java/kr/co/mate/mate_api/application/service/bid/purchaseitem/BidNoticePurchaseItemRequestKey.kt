package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType

/** target별 고정 seed와 페이지별 전역 requestKey를 한 형식으로 만든다. */
object BidNoticePurchaseItemRequestKey {
    fun seed(
        collectionRunId: Long,
        bidNoticeId: Long,
        businessType: BidType,
    ): String = "NARA:PURCHASE_ITEM:run=$collectionRunId:target=$bidNoticeId:business=${businessType.name}"

    fun page(
        seed: String,
        pageNo: Int,
    ): String = "$seed:page=$pageNo"
}
