package kr.co.mate.mate_api.application.service.industry.sourcepayload.event

import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.core.task.TaskRejectedException
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/** 원문/Job이 실제 commit된 뒤에만 공통 실행기에 제출한다. */
@Component
class IndustrySourcePayloadReceivedEventListener(
    private val dispatcher: NaraSourcePayloadJobDispatcher,
) {
    /**
     * rollback이면 호출되지 않는다. queue 거절은 공통 DB recovery가 회수한다.
     * @param event 이번에 새로 접수한 업종 Job의 식별자
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun handle(event: MateEvent<IndustrySourcePayloadReceivedPayload>) {
        try {
            dispatcher.dispatch(event.payload.jobId)
        } catch (_: TaskRejectedException) {
            AppLog.warn(log, "INDUSTRY_JOB_SUBMISSION_REJECTED", "jobId=${event.payload.jobId}")
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(IndustrySourcePayloadReceivedEventListener::class.java)
    }
}
