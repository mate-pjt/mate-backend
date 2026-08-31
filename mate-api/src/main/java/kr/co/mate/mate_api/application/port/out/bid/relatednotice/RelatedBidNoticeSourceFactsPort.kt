package kr.co.mate.mate_api.application.port.out.bid.relatednotice

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 기준 공고의 저장 상태와 추천 기준이 되는 공식 업종·구매품목을 DB에서 읽는다. */
interface RelatedBidNoticeSourceFactsPort {
    /**
     * 삭제 표시된 행까지 포함해 기준 공고가 저장되어 있는지 확인한다.
     *
     * @param bidNoticeId 추천 기준으로 사용할 공고 ID
     * @return 저장된 공고의 상태이며, 해당 ID가 없으면 null
     */
    fun findState(bidNoticeId: Long): RelatedBidNoticeSourceStateReadModel?

    /**
     * 선택된 공고·분류 범위에서 확정된 참가 업종과 현재 구매품목을 읽는다.
     *
     * @param query 업종·품목을 읽을 공고, 업무 유형과 선택 분류
     * @return 같은 업종·품목 공고를 찾는 데 사용할 식별값
     */
    fun findMatchFacts(query: RelatedBidNoticeSourceFactsQuery): RelatedBidNoticeSourceMatchFactsReadModel
}

/** 기준 공고의 존재와 업무 유형을 확인하고 삭제된 상세 조회만 제외하기 위한 저장 상태다. */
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
