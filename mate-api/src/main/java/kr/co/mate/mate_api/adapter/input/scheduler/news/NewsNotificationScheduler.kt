package kr.co.mate.mate_api.adapter.input.scheduler.news

import kr.co.mate.mate_api.application.port.input.news.ProcessNewsNotificationsUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 처음 발행한 소식의 알림을 짧은 주기로 접수한다. 중복 실행은 ShedLock으로 줄이고, 한 번만 접수되는 것은 대기 행의 실행권이 보장한다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.news.notification",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class NewsNotificationScheduler(
    private val useCase: ProcessNewsNotificationsUseCase,
) {
    /** 소식 발행은 드물어 한 번에 한 건만 처리한다. 실패해도 다음 주기에 다시 시도한다. */
    @Scheduled(fixedDelayString = "\${mate.news.notification.fixed-delay:10s}")
    @SchedulerLock(
        name = "newsNotificationWorkerLock",
        lockAtLeastFor = "\${mate.news.notification.lock-at-least-for:1s}",
        lockAtMostFor = "\${mate.news.notification.lock-at-most-for:5m}",
    )
    fun process() {
        try {
            if (useCase.processNext()) AppLog.info(log, "news_notification_processed", "processed=1")
        } catch (exception: RuntimeException) {
            AppLog.error(log, "news_notification_run_failed", "exceptionType=${exception.javaClass.simpleName}")
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(NewsNotificationScheduler::class.java)
    }
}
