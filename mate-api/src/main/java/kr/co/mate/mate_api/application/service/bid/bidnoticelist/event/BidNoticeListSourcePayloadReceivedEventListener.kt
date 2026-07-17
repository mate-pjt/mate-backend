package kr.co.mate.mate_api.application.service.bid.bidnoticelist.event

import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.core.task.TaskRejectedException
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 공고 목록 원문 처리 Job과 원문 JSON 저장 transaction이 commit된 뒤 공통 worker를 시작한다.
 *
 * 원본 저장이 rollback되면 이 listener는 실행되지 않으므로 존재하지 않는 payload를 처리하지 않는다.
 */
@Component
class BidNoticeListSourcePayloadReceivedEventListener(
    private val dispatcher: NaraSourcePayloadJobDispatcher,
) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun handle(event: MateEvent<BidNoticeListSourcePayloadReceivedPayload>) {
        try {
            dispatcher.dispatch(event.payload.jobId)
        } catch (exception: TaskRejectedException) {
            AppLog.warn(
                log,
                "BID_NOTICE_SOURCE_PAYLOAD_ASYNC_SUBMISSION_REJECTED",
                "일반 공고 원문 JSON 비동기 제출이 거부됐습니다. 이후 DB 복구 작업이 다시 제출합니다. jobId=${event.payload.jobId}",
                exception,
            )
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeListSourcePayloadReceivedEventListener::class.java)
    }
}
