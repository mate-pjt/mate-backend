package kr.co.mate.mate_api.application.port.out.bid.relatednotice

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 저장된 기준 공고의 상태와 관련공고를 찾을 때 사용할 공식 업종·구매품목을 제공한다. */
interface RelatedBidNoticeSourceFactsPort {
    /**
     * 삭제 표시된 행까지 포함해 기준 공고가 저장되어 있는지 확인한다.
     *
     * @param bidNoticeId 업종·품목 비교 기준으로 사용할 공고 ID
     * @return 공고 상태와 마감·삭제 시각. 해당 ID가 저장되어 있지 않으면 null
     */
    fun findState(bidNoticeId: Long): RelatedBidNoticeSourceStateReadModel?

    /**
     * 선택된 공고·분류 범위에서 확정된 참가 업종과 현재 구매품목을 읽는다.
     *
     * @param query 기준 공고 ID·업무 유형과 물품 분류 범위. 선택 분류가 없으면 공고 전체 범위
     * @return 참가 업종 코드와 구매품목 번호. 두 값이 모두 비어 있으면 비교 기준이 없는 상태
     */
    fun findMatchFacts(query: RelatedBidNoticeSourceFactsQuery): RelatedBidNoticeSourceMatchFactsReadModel
}

/** 기준 공고의 ID·업무 유형·공고 상태와 마감·삭제 시각을 담는다. */
data class RelatedBidNoticeSourceStateReadModel(
    val bidNoticeId: Long,
    val bidType: BidType,
    val status: BidNoticeStatus,
    val bidEndAt: OffsetDateTime?,
    val deletedAt: OffsetDateTime?,
)

/** 기준 공고 전체 또는 선택한 하나의 물품 분류에서 업종·품목을 읽기 위한 조건이다. */
data class RelatedBidNoticeSourceFactsQuery(
    val bidNoticeId: Long,
    val bidType: BidType,
    val selectedBidClsfcNo: String?,
)

/** 현재 유효한 참가 업종 코드와 구매품목 번호를 담는다. */
data class RelatedBidNoticeSourceMatchFactsReadModel(
    val industryCodes: Set<String>,
    val purchaseItems: List<PurchaseItem>,
) {
    /** 구매품목 하나의 세부품명번호와 물품분류번호이며, 확인되지 않은 번호는 null이다. */
    data class PurchaseItem(
        val detailedItemNo: String?,
        val itemClassificationNo: String?,
    )
}
