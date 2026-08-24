package kr.co.mate.mate_api.application.port.out.bid.relatednotice

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 선택된 exact-match 기준으로 활성 관련 공고 Slice를 DB에서 조회한다. */
fun interface RelatedBidNoticeCandidateQueryPort {
    /** target 중복 제거와 안정 정렬을 적용하고 size보다 한 건 더 조회해 hasNext를 계산한다. */
    fun findSlice(query: RelatedBidNoticeCandidateQuery): RelatedBidNoticeCandidateSliceReadModel
}

/** 서로 다른 fallback 기준을 한 query에서 섞지 않도록 하나의 exact-match 집합만 표현한다. */
sealed interface RelatedBidNoticeMatchCriterion {
    val values: Set<String>

    data class Industry(
        override val values: Set<String>,
    ) : RelatedBidNoticeMatchCriterion

    data class DetailedItem(
        override val values: Set<String>,
    ) : RelatedBidNoticeMatchCriterion

    data class ItemClassification(
        override val values: Set<String>,
    ) : RelatedBidNoticeMatchCriterion
}

/** Application이 확정한 source identity, 기준시각과 pagination을 persistence에 전달한다. */
data class RelatedBidNoticeCandidateQuery(
    val sourceBidNoticeId: Long,
    val bidType: BidType,
    val criterion: RelatedBidNoticeMatchCriterion,
    val requestedAt: OffsetDateTime,
    val page: Int,
    val size: Int,
) {
    val offset: Int
        get() = page * size
}

/** HTTP 재해석 없이 카드로 옮길 target identity와 표시 사실을 담은 count 없는 Slice다. */
data class RelatedBidNoticeCandidateSliceReadModel(
    val items: List<Item>,
    val hasNext: Boolean,
) {
    data class Item(
        val bidNoticeId: Long,
        val bidClsfcNo: String?,
        val knownClassificationCount: Int,
        val noticeName: String,
        val bidType: BidType,
        val participationRegionDisplayName: String?,
        val noticePublishedAt: OffsetDateTime?,
        val estimatedPrice: Long?,
        val vatAmount: Long?,
    )
}
