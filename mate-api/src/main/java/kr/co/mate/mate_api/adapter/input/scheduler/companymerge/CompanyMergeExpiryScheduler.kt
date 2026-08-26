package kr.co.mate.mate_api.adapter.input.scheduler.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.ProcessCompanyMergeExpiryUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 여러 서버의 중복 조회는 줄이고 실제 전환 여부는 회사와 case 잠금으로 다시 확인한다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.company-merge.expiry",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class CompanyMergeExpiryScheduler(
    private val useCase: ProcessCompanyMergeExpiryUseCase,
) {
    @Scheduled(fixedDelayString = "\${mate.company-merge.expiry.fixed-delay:1m}")
    @SchedulerLock(
        name = "companyMergeExpiryWorkerLock",
        lockAtLeastFor = "\${mate.company-merge.expiry.lock-at-least-for:100ms}",
        lockAtMostFor = "\${mate.company-merge.expiry.lock-at-most-for:5m}",
    )
    fun process() {
        try {
            useCase.processNext()
        } catch (_: RuntimeException) {
            AppLog.error(log, "COMPANY_MERGE_EXPIRY_WORKER_FAILED", "회사 합치기 보호 기한 처리가 실패했습니다.")
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(CompanyMergeExpiryScheduler::class.java)
    }
}
