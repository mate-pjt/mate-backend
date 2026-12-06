package kr.co.mate.mate_api.adapter.input.scheduler.notification

import kr.co.mate.mate_api.application.port.input.notification.ReleaseHeldAccountNotificationsUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 09:00 KST가 지난 야간 보류 알림을 짧은 주기로 공개한다. 중복 실행은 ShedLock으로 줄이고 한 번만 공개되는 것은 DB 갱신 조건이 보장한다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.held-account-notification-release",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class HeldAccountNotificationReleaseScheduler(
    private val useCase: ReleaseHeldAccountNotificationsUseCase,
) {
    /** 공유 잠금을 얻은 실행에서 공개 처리를 요청하고 공개한 건수만 기록한다. 실패해도 다음 주기에 다시 시도한다. */
    @Scheduled(fixedDelayString = "\${mate.held-account-notification-release.fixed-delay:30s}")
    @SchedulerLock(
        name = "heldAccountNotificationReleaseLock",
        lockAtLeastFor = "\${mate.held-account-notification-release.lock-at-least-for:1s}",
        lockAtMostFor = "\${mate.held-account-notification-release.lock-at-most-for:5m}",
    )
    fun release() {
        try {
            val released = useCase.releaseDue()
            if (released > 0) AppLog.info(log, "held_account_notification_released", "released=$released")
        } catch (exception: RuntimeException) {
            AppLog.error(log, "held_account_notification_release_failed", "exceptionType=${exception.javaClass.simpleName}")
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(HeldAccountNotificationReleaseScheduler::class.java)
    }
}
