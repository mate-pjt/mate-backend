package kr.co.mate.mate_api.adapter.out.persistence.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 마지막 성공과 공고에 귀속 가능한 최신 시도를 공개 section collection facts로 투영한다. */
@Component
internal class BidNoticeBaseAmountSectionCollectionFactsReader(
    private val successReader: BidNoticeBaseAmountSectionSuccessFactsReader,
    private val attemptReader: BidNoticeBaseAmountSectionAttemptFactsReader,
) {
    /**
     * automatic target과 공고 지정 manual request는 `collection_run_id DESC, id DESC`로 최신 시도를 정한다.
     * 더 최신 성공 run 이전의 실패는 현재 상태를 오염시키지 않는다. WINDOW 실패는 공고에 귀속할 수 없어
     * 현재 시도로 표현하지 못하지만 WINDOW가 만든 active 값은 success reader가 마지막 성공에 포함한다.
     */
    fun read(
        state: BidNoticeBaseAmountCollectionState,
        activeValueSourcePayloadIds: Set<Long>,
    ): BidNoticeSectionCollectionFacts {
        val success = successReader.read(state, activeValueSourcePayloadIds)
        val attempt = attemptReader.findLatest(state.bidNoticeId)
        if (attempt == null || success.latestRunId != null && attempt.collectionRunId < success.latestRunId) {
            return BidNoticeSectionCollectionFacts(
                requestExists = false,
                lastSuccessfulAt = success.lastSuccessfulAt,
            )
        }
        attemptReader.validate(attempt)
        if (
            success.latestRunId != null &&
            attempt.collectionRunId == success.latestRunId &&
            attempt.sourcePayloadId != null &&
            attempt.sourcePayloadId !in success.payloadIds
        ) {
            consistencyError("마지막 성공과 같은 run의 BASE_AMOUNT 시도 payload가 현재 projection에 연결되지 않았습니다.")
        }
        return BidNoticeSectionCollectionFacts(
            requestExists = true,
            operationStatus = attempt.displayOperationStatus(),
            sourceJobStatus = attempt.jobStatus,
            currentAttemptHasExternalFailure = attempt.externalFailure,
            currentAttemptMatchesContent = attempt.sourcePayloadId in success.payloadIds,
            lastAttemptedAt = attempt.updatedAt,
            lastSuccessfulAt = success.lastSuccessfulAt,
            sourceVersionAt = attempt.fetchedAt,
        )
    }

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
