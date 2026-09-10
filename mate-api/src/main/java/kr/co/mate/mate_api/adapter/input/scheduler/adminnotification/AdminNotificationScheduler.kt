package kr.co.mate.mate_api.adapter.input.scheduler.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.ProcessAdminNotificationsUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 정상 중복 실행만 ShedLock으로 줄인다. 저장 권한과 중복 방어는 DB가 소유한다. */
@Component
@ConditionalOnProperty(prefix = "mate.admin-notification", name = ["scheduler-enabled"], havingValue = "true", matchIfMissing = true)
class AdminNotificationScheduler(
    private val useCase: ProcessAdminNotificationsUseCase,
) {
    private val log = LoggerFactory.getLogger(AdminNotificationScheduler::class.java)

    /**
     * 공유 실행 잠금을 얻은 경우에만 유한 처리를 요청한다.
     * 결과는 서버 저장 집계이며 모든 발송 완료 또는 STOMP 수신을 뜻하지 않는다.
     * 실패는 원문/cause 없이 종류만 기록해 다음 실행 기회를 유지한다.
     */
    @Scheduled(
        fixedDelayString =
            "#{@'mate.admin-notification-kr.co.mate.mate_api.global.config.properties." +
                "AdminNotificationProperties'.fixedDelay}",
    )
    @SchedulerLock(
        name = "adminNotificationWorkerLock",
        lockAtLeastFor =
            "#{@'mate.admin-notification-kr.co.mate.mate_api.global.config.properties." +
                "AdminNotificationProperties'.lockAtLeastFor}",
        lockAtMostFor =
            "#{@'mate.admin-notification-kr.co.mate.mate_api.global.config.properties." +
                "AdminNotificationProperties'.lockAtMostFor}",
    )
    fun process() {
        try {
            val result = useCase.processDue()
            AppLog.info(
                log,
                "admin_notification_run_completed",
                "checkedCandidates=${result.checkedCandidates} deliveredRecipients=${result.deliveredRecipients} " +
                    "recoveredRecipients=${result.recoveredRecipients} failedBatches=${result.failedBatches}",
            )
        } catch (exception: RuntimeException) {
            AppLog.error(log, "admin_notification_run_failed", "exceptionType=${exception.javaClass.simpleName}")
        }
    }
}
