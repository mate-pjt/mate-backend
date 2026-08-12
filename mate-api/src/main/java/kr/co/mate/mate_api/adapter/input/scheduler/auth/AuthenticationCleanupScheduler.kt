package kr.co.mate.mate_api.adapter.input.scheduler.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthCleanupUseCase
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** ShedLock으로 단일 실행을 보장하고 cleanup 실행당 완료 또는 실패 운영 event 하나만 남긴다. */
@Component
class AuthenticationCleanupScheduler(
    private val useCase: AuthCleanupUseCase,
) {
    /** application service가 commit 누적 결과를 기록하게 하고 최종 예외만 scheduler 경계에서 실패 event로 바꾼다. */
    @Scheduled(cron = "\${mate.auth.cleanup.cron}", zone = "\${mate.auth.cleanup.zone}")
    @SchedulerLock(
        name = "authenticationCleanupLock",
        lockAtLeastFor = "\${mate.auth.cleanup.lock-at-least-for}",
        lockAtMostFor = "\${mate.auth.cleanup.lock-at-most-for}",
    )
    fun cleanup() {
        try {
            useCase.cleanup()
        } catch (exception: RuntimeException) {
            useCase.recordFailure(exception.javaClass.simpleName)
        }
    }
}
