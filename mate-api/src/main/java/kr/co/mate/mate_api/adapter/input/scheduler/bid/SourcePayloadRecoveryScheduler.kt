package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadRecoveryUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class SourcePayloadRecoveryScheduler(
    private val recoveryUseCase: SourcePayloadRecoveryUseCase,
) {
    /**
     * event 유실, async 제출 실패, 서버 재시작으로 남은 source payload를 주기적으로 복구한다.
     *
     * ShedLock은 여러 서버의 scan 중복을 줄이고, 실제 중복 처리 방지는 DB claim과 processing token이 담당한다.
     */
    @Scheduled(fixedDelayString = "\${mate.source-payload.recovery-fixed-delay:1m}")
    @SchedulerLock(
        name = "sourcePayloadRecoveryLock",
        lockAtLeastFor = "\${mate.source-payload.recovery-lock-at-least-for:5s}",
        lockAtMostFor = "\${mate.source-payload.recovery-lock-at-most-for:5m}",
    )
    fun recoverSourcePayloads() {
        try {
            val result = recoveryUseCase.recover()
            AppLog.info(
                log,
                "SOURCE_PAYLOAD_RECOVERY_COMPLETED",
                "source payload recovery 완료. candidates=${result.candidateCount}, submitted=${result.submittedCount}, failed=${result.submissionFailedCount}",
            )
        } catch (exception: RuntimeException) {
            AppLog.error(log, "SOURCE_PAYLOAD_RECOVERY_FAILURE", "source payload recovery 실행 실패", exception)
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(SourcePayloadRecoveryScheduler::class.java)
    }
}
