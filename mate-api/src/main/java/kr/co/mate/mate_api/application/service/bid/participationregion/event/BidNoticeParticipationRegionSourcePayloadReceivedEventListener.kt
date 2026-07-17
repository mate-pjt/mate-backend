package kr.co.mate.mate_api.application.service.bid.participationregion.event

import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.core.task.TaskRejectedException
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 참가가능지역 원문 JSON 저장 transaction이 commit된 뒤 정규화 작업을 시작한다.
 */
@Component
class BidNoticeParticipationRegionSourcePayloadReceivedEventListener(
    private val dispatcher: NaraSourcePayloadJobDispatcher,
) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun handle(event: MateEvent<BidNoticeParticipationRegionSourcePayloadReceivedPayload>) {
        try {
            dispatcher.dispatch(event.payload.jobId)
        } catch (exception: TaskRejectedException) {
            AppLog.warn(
                log,
                "PARTICIPATION_REGION_ASYNC_SUBMISSION_REJECTED",
                "참가가능지역 원문 JSON 비동기 제출이 거부됐습니다. 이후 DB 복구 작업이 다시 제출합니다. jobId=${event.payload.jobId}",
                exception,
            )
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeParticipationRegionSourcePayloadReceivedEventListener::class.java)
    }
}
