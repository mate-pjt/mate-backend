package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.service.bid.BidNoticeSectionCollectionPolicy

/** 개찰·낙찰 저장 결과와 수집 상태를 목록·독립 API의 동일 표시 계약으로 변환한다. */
internal object BidNoticeResultDisplayPolicy {
    fun project(
        collectionFacts: BidNoticeSectionCollectionFacts,
        hasResults: Boolean,
    ): Projection {
        val collectionState = BidNoticeSectionCollectionPolicy.project(collectionFacts)
        val completeness =
            when {
                hasResults -> BidNoticeResultSectionCompleteness.RESULTS_AVAILABLE
                collectionState.status == BidNoticeSectionCollectionStatus.SUCCEEDED ->
                    BidNoticeResultSectionCompleteness.NOT_PUBLISHED
                else -> BidNoticeResultSectionCompleteness.NOT_EVALUATED
            }
        return Projection(collectionState, completeness)
    }

    data class Projection(
        val collectionState: BidNoticeSectionCollectionState,
        val completeness: BidNoticeResultSectionCompleteness,
    )
}
