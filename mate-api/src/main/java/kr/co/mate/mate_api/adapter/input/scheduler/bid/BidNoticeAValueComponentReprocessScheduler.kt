package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 승인된 A 구성항목 정의의 제한 재처리를 작은 batch로 진행한다. */
@Component
class BidNoticeAValueComponentReprocessScheduler(
    private val useCase: BidNoticeAValueComponentReprocessUseCase,
) {
    @Scheduled(fixedDelayString = "\${mate.a-component-reprocess.fixed-delay:10s}")
    @SchedulerLock(
        name = "bidNoticeAValueComponentReprocessLock",
        lockAtLeastFor = "\${mate.a-component-reprocess.lock-at-least-for:1s}",
        lockAtMostFor = "\${mate.a-component-reprocess.lock-at-most-for:5m}",
    )
    fun reprocess() {
        try {
            if (useCase.processNext()) {
                AppLog.info(log, "A_COMPONENT_REPROCESS_BATCH_COMPLETED", "A 구성항목 원문 재처리 batch를 마쳤습니다.")
            }
        } catch (exception: RuntimeException) {
            AppLog.error(log, "A_COMPONENT_REPROCESS_BATCH_FAILED", "A 구성항목 원문 재처리 scheduler가 실패했습니다.", exception)
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeAValueComponentReprocessScheduler::class.java)
    }
}
