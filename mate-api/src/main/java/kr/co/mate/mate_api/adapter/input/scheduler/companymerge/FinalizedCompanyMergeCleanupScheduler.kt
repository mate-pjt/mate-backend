package kr.co.mate.mate_api.adapter.input.scheduler.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.DiscoverFinalizedCompanyMergeCleanupUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ProcessFinalizedCompanyMergeCleanupUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 성공 후 정리 탐색·처리량을 tick마다 제한하고 실제 중복 실행은 DB lease로 제어한다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.company-merge.finalized-cleanup",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class FinalizedCompanyMergeCleanupScheduler(
    private val discovery: DiscoverFinalizedCompanyMergeCleanupUseCase,
    private val processing: ProcessFinalizedCompanyMergeCleanupUseCase,
    @Value("\${mate.company-merge.finalized-cleanup.batch-size:100}") private val batchSize: Int = 100,
) {
    init {
        require(batchSize in 1..1000) { "성공 정리 batch는 1~1000이어야 합니다." }
    }

    /** 한 tick에서 과거 후보와 기존 job을 각각 설정 상한까지만 처리하고 개별 실패 뒤에도 다음 job의 기회를 유지한다. */
    @Scheduled(fixedDelayString = "\${mate.company-merge.finalized-cleanup.fixed-delay:1m}")
    @SchedulerLock(
        name = "finalizedCompanyMergeCleanupWorkerLock",
        lockAtLeastFor = "\${mate.company-merge.finalized-cleanup.lock-at-least-for:100ms}",
        lockAtMostFor = "\${mate.company-merge.finalized-cleanup.lock-at-most-for:5m}",
    )
    fun process() {
        try {
            discovery.discoverBatch(batchSize)
        } catch (_: RuntimeException) {
            AppLog.error(log, "FINALIZED_CLEANUP_DISCOVERY_TICK_FAILED", "성공 정리 과거 후보 탐색이 실패했습니다.")
        }
        repeat(batchSize) {
            try {
                if (!processing.processNext()) return
            } catch (_: RuntimeException) {
                AppLog.error(log, "FINALIZED_CLEANUP_PROCESS_TICK_FAILED", "성공 정리 작업 처리가 실패했습니다.")
            }
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(FinalizedCompanyMergeCleanupScheduler::class.java)
    }
}
