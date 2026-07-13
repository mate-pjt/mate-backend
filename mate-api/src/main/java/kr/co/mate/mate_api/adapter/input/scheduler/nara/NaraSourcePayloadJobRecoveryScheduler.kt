package kr.co.mate.mate_api.adapter.input.scheduler.nara

import kr.co.mate.mate_api.application.port.input.nara.sourcepayloadjob.NaraSourcePayloadJobRecoveryUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 처리 신호 유실과 서버 종료로 DB에 남은 나라장터 원문 처리 Job을 주기적으로 복구한다.
 */
@Component
class NaraSourcePayloadJobRecoveryScheduler(
    private val recoveryUseCase: NaraSourcePayloadJobRecoveryUseCase,
) {
    /**
     * ShedLock으로 여러 서버의 중복 조회를 줄이고, 실제 중복 처리는 DB claim과 처리 token으로 차단한다.
     */
    @Scheduled(fixedDelayString = "\${mate.source-payload.recovery-fixed-delay:1m}")
    @SchedulerLock(
        name = "naraSourcePayloadJobRecoveryLock",
        lockAtLeastFor = "\${mate.source-payload.recovery-lock-at-least-for:5s}",
        lockAtMostFor = "\${mate.source-payload.recovery-lock-at-most-for:5m}",
    )
    fun recoverJobs() {
        try {
            val result = recoveryUseCase.recover()
            AppLog.info(
                log,
                "NARA_SOURCE_PAYLOAD_JOB_RECOVERY_COMPLETED",
                "나라장터 원문 처리 Job 복구를 마쳤습니다. " +
                    "candidates=${result.candidateCount}, submitted=${result.submittedCount}, " +
                    "submissionFailed=${result.submissionFailedCount}, exhaustedFailed=${result.exhaustedFailedCount}",
            )
        } catch (exception: RuntimeException) {
            AppLog.error(
                log,
                "NARA_SOURCE_PAYLOAD_JOB_RECOVERY_FAILURE",
                "나라장터 원문 처리 Job 복구 실행에 실패했습니다.",
                exception,
            )
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(NaraSourcePayloadJobRecoveryScheduler::class.java)
    }
}
