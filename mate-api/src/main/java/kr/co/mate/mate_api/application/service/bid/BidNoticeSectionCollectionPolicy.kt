package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionReasonCode
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 목록과 상세이 공유하는 독립 section 수집 상태 판정 policy다. */
object BidNoticeSectionCollectionPolicy {
    /** 전체 보강 작업이 끝난 뒤에만 최종 content 상태를 확정하고, 진행 중에는 개별 source job의 선행 완료를 중간 상태로 본다. */
    fun projectEnrichment(facts: BidNoticeSectionCollectionFacts): BidNoticeSectionCollectionState {
        if (facts.operationStatus == null && !facts.requestExists) {
            return when (facts.contentStatus) {
                BidNoticeEnrichmentStatus.HAS_ROWS, BidNoticeEnrichmentStatus.NO_ROWS ->
                    legacyContentState(facts, BidNoticeSectionCollectionStatus.SUCCEEDED)
                BidNoticeEnrichmentStatus.FETCH_FAILED ->
                    legacyContentState(facts, BidNoticeSectionCollectionStatus.FAILED)
                null, BidNoticeEnrichmentStatus.UNKNOWN -> project(facts)
            }
        }
        val terminalContentRequired =
            facts.operationStatus == NaraCollectionRunOperationStatus.COMPLETED ||
                (facts.operationStatus == null && facts.sourceJobStatus == NaraSourcePayloadJobStatus.PROCESSED)
        if (terminalContentRequired && facts.contentStatus == null) {
            invariantViolation("완료된 보강 section에 content 상태가 없습니다.")
        }
        if (facts.currentAttemptMatchesContent && facts.contentStatus == BidNoticeEnrichmentStatus.UNKNOWN) {
            invariantViolation("현재 보강 시도에 UNKNOWN content 상태가 연결되었습니다.")
        }
        if (
            terminalContentRequired &&
            !facts.currentAttemptMatchesContent
        ) {
            val freshness =
                if (facts.lastSuccessfulAt == null) BidNoticeSectionFreshness.NO_SUCCESS else BidNoticeSectionFreshness.STALE
            return BidNoticeSectionCollectionState(
                status = BidNoticeSectionCollectionStatus.PARTIALLY_FAILED,
                reasonCode = BidNoticeSectionCollectionReasonCode.CURRENT_RESULT_NOT_CONFIRMED,
                freshness = freshness,
                lastAttemptedAt = facts.lastAttemptedAt,
                lastSuccessfulAt = facts.lastSuccessfulAt,
                sourceVersionAt = facts.sourceVersionAt,
            )
        }
        return project(facts)
    }

    private fun legacyContentState(
        facts: BidNoticeSectionCollectionFacts,
        status: BidNoticeSectionCollectionStatus,
    ): BidNoticeSectionCollectionState =
        BidNoticeSectionCollectionState(
            status = status,
            reasonCode =
                if (status == BidNoticeSectionCollectionStatus.SUCCEEDED) {
                    BidNoticeSectionCollectionReasonCode.COLLECTION_COMPLETED
                } else {
                    BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING_FAILED
                },
            freshness =
                when {
                    status == BidNoticeSectionCollectionStatus.SUCCEEDED -> BidNoticeSectionFreshness.CURRENT
                    facts.lastSuccessfulAt == null -> BidNoticeSectionFreshness.NO_SUCCESS
                    else -> BidNoticeSectionFreshness.STALE
                },
            lastAttemptedAt = facts.lastAttemptedAt,
            lastSuccessfulAt = facts.lastSuccessfulAt,
            sourceVersionAt = facts.sourceVersionAt,
        )

    fun project(facts: BidNoticeSectionCollectionFacts): BidNoticeSectionCollectionState {
        val (status, reason) = statusAndReason(facts)
        val freshness =
            when {
                facts.lastSuccessfulAt == null -> BidNoticeSectionFreshness.NO_SUCCESS
                status == BidNoticeSectionCollectionStatus.SUCCEEDED && facts.currentAttemptMatchesContent ->
                    BidNoticeSectionFreshness.CURRENT
                status == BidNoticeSectionCollectionStatus.SUCCEEDED && !facts.requestExists -> BidNoticeSectionFreshness.CURRENT
                else -> BidNoticeSectionFreshness.STALE
            }
        return BidNoticeSectionCollectionState(
            status = status,
            reasonCode = reason,
            freshness = freshness,
            lastAttemptedAt = facts.lastAttemptedAt,
            lastSuccessfulAt = facts.lastSuccessfulAt,
            sourceVersionAt = facts.sourceVersionAt,
        )
    }

    private fun statusAndReason(
        facts: BidNoticeSectionCollectionFacts,
    ): Pair<BidNoticeSectionCollectionStatus, BidNoticeSectionCollectionReasonCode> =
        when {
            facts.currentAttemptHasExternalFailure ->
                BidNoticeSectionCollectionStatus.FAILED to
                    BidNoticeSectionCollectionReasonCode.EXTERNAL_COLLECTION_FAILED
            facts.operationStatus == NaraCollectionRunOperationStatus.SKIPPED ->
                BidNoticeSectionCollectionStatus.FAILED to BidNoticeSectionCollectionReasonCode.UPSTREAM_SKIPPED
            facts.operationStatus == NaraCollectionRunOperationStatus.ABORTED ->
                BidNoticeSectionCollectionStatus.FAILED to BidNoticeSectionCollectionReasonCode.COLLECTION_ABORTED
            facts.sourceJobStatus == NaraSourcePayloadJobStatus.FAILED ||
                facts.operationStatus == NaraCollectionRunOperationStatus.FAILED ||
                (facts.currentAttemptMatchesContent && facts.contentStatus == BidNoticeEnrichmentStatus.FETCH_FAILED) ->
                BidNoticeSectionCollectionStatus.FAILED to
                    BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING_FAILED
            facts.sourceJobStatus == NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED ||
                facts.operationStatus == NaraCollectionRunOperationStatus.PARTIALLY_FAILED ->
                BidNoticeSectionCollectionStatus.PARTIALLY_FAILED to
                    BidNoticeSectionCollectionReasonCode.ITEM_PROCESSING_PARTIALLY_FAILED
            facts.sourceJobStatus == NaraSourcePayloadJobStatus.PROCESSING ->
                BidNoticeSectionCollectionStatus.PROCESSING to BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING
            facts.operationStatus == NaraCollectionRunOperationStatus.RUNNING ->
                BidNoticeSectionCollectionStatus.PROCESSING to BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING
            facts.sourceJobStatus == NaraSourcePayloadJobStatus.RETRY_WAIT ->
                BidNoticeSectionCollectionStatus.PENDING to BidNoticeSectionCollectionReasonCode.WAITING_FOR_RETRY
            facts.sourceJobStatus == NaraSourcePayloadJobStatus.RECEIVED ||
                facts.operationStatus == NaraCollectionRunOperationStatus.PENDING ->
                BidNoticeSectionCollectionStatus.PENDING to BidNoticeSectionCollectionReasonCode.WAITING_FOR_SOURCE
            facts.currentAttemptMatchesContent &&
                facts.contentStatus in setOf(BidNoticeEnrichmentStatus.HAS_ROWS, BidNoticeEnrichmentStatus.NO_ROWS) ->
                BidNoticeSectionCollectionStatus.SUCCEEDED to BidNoticeSectionCollectionReasonCode.COLLECTION_COMPLETED
            facts.sourceJobStatus == NaraSourcePayloadJobStatus.PROCESSED ||
                facts.operationStatus == NaraCollectionRunOperationStatus.COMPLETED ->
                BidNoticeSectionCollectionStatus.SUCCEEDED to BidNoticeSectionCollectionReasonCode.COLLECTION_COMPLETED
            facts.lastSuccessfulAt != null && !facts.requestExists ->
                BidNoticeSectionCollectionStatus.SUCCEEDED to BidNoticeSectionCollectionReasonCode.COLLECTION_COMPLETED
            facts.requestExists ->
                BidNoticeSectionCollectionStatus.PENDING to BidNoticeSectionCollectionReasonCode.WAITING_FOR_SOURCE
            else ->
                BidNoticeSectionCollectionStatus.NOT_REQUESTED to BidNoticeSectionCollectionReasonCode.NO_COLLECTION_REQUEST
        }

    private fun invariantViolation(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
