package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionReasonCode
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.service.bid.BidNoticeSectionCollectionPolicy
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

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

    /** notice aggregate를 복사하지 않고 한 canonical 분류의 raw facts만 표시 상태로 변환한다. */
    fun projectClassification(
        facts: BidNoticeResultSectionReadModel.ClassificationFacts,
        hasResults: Boolean,
    ): Projection {
        if (
            facts.collectionFacts.currentAttemptMatchesContent &&
            (!facts.hasSuccessfulEvidence || facts.hasFailureEvidence)
        ) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "현재 결과 확인 성공과 분류 raw facts가 모순됩니다.")
        }
        if (
            !hasResults &&
            facts.collectionFacts.requestExists &&
            facts.collectionFacts.currentAttemptMatchesContent &&
            facts.hasSuccessfulEvidence &&
            !facts.hasFailureEvidence
        ) {
            return Projection(
                BidNoticeSectionCollectionState(
                    status = BidNoticeSectionCollectionStatus.SUCCEEDED,
                    reasonCode = BidNoticeSectionCollectionReasonCode.CURRENT_RESULT_NOT_CONFIRMED,
                    freshness = BidNoticeSectionFreshness.CURRENT,
                    lastAttemptedAt = facts.collectionFacts.lastAttemptedAt,
                    lastSuccessfulAt = facts.collectionFacts.lastSuccessfulAt,
                    sourceVersionAt = facts.collectionFacts.sourceVersionAt,
                ),
                BidNoticeResultSectionCompleteness.NOT_PUBLISHED,
            )
        }
        val collectionState = BidNoticeSectionCollectionPolicy.project(facts.collectionFacts)
        return Projection(
            collectionState,
            if (hasResults) BidNoticeResultSectionCompleteness.RESULTS_AVAILABLE else BidNoticeResultSectionCompleteness.NOT_EVALUATED,
        )
    }

    data class Projection(
        val collectionState: BidNoticeSectionCollectionState,
        val completeness: BidNoticeResultSectionCompleteness,
    )
}
