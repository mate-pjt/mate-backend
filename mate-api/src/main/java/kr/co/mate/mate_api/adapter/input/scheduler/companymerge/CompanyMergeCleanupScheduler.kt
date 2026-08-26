package kr.co.mate.mate_api.adapter.input.scheduler.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.ProcessCompanyMergeCleanupUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 정리 후보 조회의 중복을 줄이고 실제 한 건 소유권은 DB job lease가 보장한다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.company-merge.cleanup",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class CompanyMergeCleanupScheduler(
    private val useCase: ProcessCompanyMergeCleanupUseCase,
) {
    @Scheduled(fixedDelayString = "\${mate.company-merge.cleanup.fixed-delay:1m}")
    @SchedulerLock(
        name = "companyMergeCleanupWorkerLock",
        lockAtLeastFor = "\${mate.company-merge.cleanup.lock-at-least-for:100ms}",
        lockAtMostFor = "\${mate.company-merge.cleanup.lock-at-most-for:5m}",
    )
    fun process() {
        try {
            useCase.processNext()
        } catch (_: RuntimeException) {
            AppLog.error(log, "COMPANY_MERGE_CLEANUP_WORKER_FAILED", "회사 합치기 DB 정리가 실패했습니다.")
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(CompanyMergeCleanupScheduler::class.java)
    }
}
