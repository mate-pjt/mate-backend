package kr.co.mate.mate_api.application.service.bid.relatednotice

import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeRelationType
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeMatchCriterion
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceMatchFactsReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType

/** 공고 유형과 source scope 전체의 사실로 하나의 관련 공고 일치 기준을 고른다. */
internal object RelatedBidNoticeRelationPolicy {
    /** 일부 품목의 nullable 값 때문에 기준을 섞지 않고 승인된 우선순위의 첫 non-empty 집합만 선택한다. */
    fun decide(
        bidType: BidType,
        facts: RelatedBidNoticeSourceMatchFactsReadModel,
    ): Decision? {
        val industryCodes = facts.industryCodes.filterTo(linkedSetOf(), String::isNotBlank)
        val detailedItemNos =
            facts.purchaseItems
                .mapNotNull { it.detailedItemNo?.takeIf(String::isNotBlank) }
                .toCollection(linkedSetOf())
        val itemClassificationNos =
            facts.purchaseItems
                .mapNotNull { it.itemClassificationNo?.takeIf(String::isNotBlank) }
                .toCollection(linkedSetOf())

        return when (bidType) {
            BidType.CONSTRUCTION -> industry(industryCodes)
            BidType.GOODS -> detailed(detailedItemNos) ?: itemClassification(itemClassificationNos)
            BidType.SERVICE ->
                industry(industryCodes)
                    ?: detailed(detailedItemNos)
                    ?: itemClassification(itemClassificationNos)
        }
    }

    private fun industry(values: Set<String>): Decision? =
        values.takeIf(Set<String>::isNotEmpty)?.let {
            Decision(RelatedBidNoticeRelationType.INDUSTRY, RelatedBidNoticeMatchCriterion.Industry(it))
        }

    private fun detailed(values: Set<String>): Decision? =
        values.takeIf(Set<String>::isNotEmpty)?.let {
            Decision(RelatedBidNoticeRelationType.DETAILED_ITEM, RelatedBidNoticeMatchCriterion.DetailedItem(it))
        }

    private fun itemClassification(values: Set<String>): Decision? =
        values.takeIf(Set<String>::isNotEmpty)?.let {
            Decision(
                RelatedBidNoticeRelationType.ITEM_CLASSIFICATION,
                RelatedBidNoticeMatchCriterion.ItemClassification(it),
            )
        }

    /** 응답에 공개할 기준과 persistence가 실행할 exact-match 조건을 같은 결정으로 묶는다. */
    data class Decision(
        val relationType: RelatedBidNoticeRelationType,
        val criterion: RelatedBidNoticeMatchCriterion,
    )
}
