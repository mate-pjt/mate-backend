package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraStaleCollectionRunRecoveryUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 파이프라인이 끝내지 못하고 남긴 수집 실행을 주기적으로 실패 처리해 묶인 공고를 풀어 준다. */
@Component
class NaraStaleCollectionRunRecoveryScheduler(
    private val recoveryUseCase: NaraStaleCollectionRunRecoveryUseCase,
) {
    @Scheduled(fixedDelayString = "\${mate.collection-run.stale-recovery-fixed-delay:10m}")
    @SchedulerLock(
        name = "naraStaleCollectionRunRecoveryLock",
        lockAtLeastFor = "\${mate.collection-run.stale-recovery-lock-at-least-for:5s}",
        lockAtMostFor = "\${mate.collection-run.stale-recovery-lock-at-most-for:10m}",
    )
    fun recover() {
        try {
            val operationCount = recoveryUseCase.recover()
            if (operationCount > 0) {
                AppLog.info(
                    log,
                    "NARA_STALE_COLLECTION_RUN_RECOVERY_COMPLETED",
                    "오래 끝나지 않은 수집 작업 정리를 마쳤습니다. operationCount=$operationCount",
                )
            }
        } catch (exception: RuntimeException) {
            AppLog.error(
                log,
                "NARA_STALE_COLLECTION_RUN_RECOVERY_FAILED",
                "오래 끝나지 않은 수집 작업 정리에 실패했습니다.",
                exception,
            )
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(NaraStaleCollectionRunRecoveryScheduler::class.java)
    }
}
