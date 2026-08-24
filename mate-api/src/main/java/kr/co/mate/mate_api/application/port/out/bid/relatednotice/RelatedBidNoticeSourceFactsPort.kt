package kr.co.mate.mate_api.application.port.out.bid.relatednotice

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 현재 공고의 lifecycle과 공식 업종·구매품목 사실을 같은 persistence 경계에서 읽는다. */
interface RelatedBidNoticeSourceFactsPort {
    /** soft-delete 여부까지 포함해 공고가 실제로 저장되어 있는지 확인한다. */
    fun findState(bidNoticeId: Long): RelatedBidNoticeSourceStateReadModel?

    /** 기존 분류 선택이 확정한 범위에서 최종 publication과 활성 구매품목 사실을 읽는다. */
    fun findMatchFacts(query: RelatedBidNoticeSourceFactsQuery): RelatedBidNoticeSourceMatchFactsReadModel
}

/** 종료·취소·삭제 정책을 application이 판단할 때 사용하는 현재 공고 상태다. */
data class RelatedBidNoticeSourceStateReadModel(
    val bidNoticeId: Long,
    val bidType: BidType,
    val status: BidNoticeStatus,
    val bidEndAt: OffsetDateTime?,
    val deletedAt: OffsetDateTime?,
)

/** 물품·용역에서 선택된 분류만 source 품목 범위로 제한하기 위한 query다. */
data class RelatedBidNoticeSourceFactsQuery(
    val bidNoticeId: Long,
    val bidType: BidType,
    val selectedBidClsfcNo: String?,
)

/** 최종 유효 참가 업종 코드와 현재 활성 구매품목 식별값을 함께 보존한다. */
data class RelatedBidNoticeSourceMatchFactsReadModel(
    val industryCodes: Set<String>,
    val purchaseItems: List<PurchaseItem>,
) {
    /** source 범위의 한 구매품목이 제공하는 두 단계 exact-match 식별값이다. */
    data class PurchaseItem(
        val detailedItemNo: String?,
        val itemClassificationNo: String?,
    )
}
