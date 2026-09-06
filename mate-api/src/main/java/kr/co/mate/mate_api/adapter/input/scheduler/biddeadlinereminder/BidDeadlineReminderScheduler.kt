package kr.co.mate.mate_api.adapter.input.scheduler.biddeadlinereminder

import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.ProcessBidDeadlineRemindersUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 서버 간 중복 실행을 ShedLock으로 줄이고, 자격·중복·재시도 판단은 처리 유스케이스에 맡긴다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.bid-deadline-reminder",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class BidDeadlineReminderScheduler(
    private val useCase: ProcessBidDeadlineRemindersUseCase,
) {
    private val log = LoggerFactory.getLogger(BidDeadlineReminderScheduler::class.java)

    /**
     * 공유 잠금을 얻은 실행에서 미전달 알림 처리를 요청하고 집계만 기록한다.
     * 잠금을 얻지 못하면 Spring의 ShedLock 프록시가 호출을 건너뛴다.
     * 처리 실패는 안전한 오류 종류만 기록하며 다음 실행 기회를 유지한다.
     * 최대 잠금 시간은 만료 후 중첩을 막는 강제 종료 보장이 아니므로 저장 정확성은 DB가 보호한다.
     */
    @Scheduled(fixedDelayString = "\${mate.bid-deadline-reminder.fixed-delay:10s}")
    @SchedulerLock(
        name = "bidDeadlineReminderWorkerLock",
        lockAtLeastFor = "\${mate.bid-deadline-reminder.lock-at-least-for:1s}",
        lockAtMostFor = "\${mate.bid-deadline-reminder.lock-at-most-for:5m}",
    )
    fun process() {
        try {
            val result = useCase.processDue()
            // 원문·계정 목록 없이 커밋된 신규 수와 처리 상태만 남긴다.
            val summary =
                "checkedCandidates=${result.checkedCandidates} createdNotifications=${result.createdNotifications} " +
                    "excludedRecipients=${result.excludedRecipients} failedBatches=${result.failedBatches}"
            if (result.failedBatches > 0) {
                AppLog.warn(log, "bid_deadline_reminder_run_partial_failure", summary)
            } else {
                AppLog.info(log, "bid_deadline_reminder_run_completed", summary)
            }
        } catch (exception: RuntimeException) {
            AppLog.error(log, "bid_deadline_reminder_run_failed", "exceptionType=${exception.javaClass.simpleName}")
        }
    }
}
