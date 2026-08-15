package kr.co.mate.mate_api.adapter.input.scheduler.companyprofile

import kr.co.mate.mate_api.application.port.input.companyprofile.ProcessCompanyProfileReportProjectionPageUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 설정이 켜진 동안 한 tick에 report job recovery 또는 bounded page 한 건만 처리한다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.company-profile.report-projection-worker",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class CompanyProfileReportProjectionScheduler(
    private val useCase: ProcessCompanyProfileReportProjectionPageUseCase,
) {
    /** 설정된 tick마다 stale recovery 또는 bounded page 한 건만 처리한다. */
    @Scheduled(fixedDelayString = "\${mate.company-profile.report-projection-worker.fixed-delay:1s}")
    @SchedulerLock(
        name = "companyProfileReportProjectionWorkerLock",
        lockAtLeastFor = "\${mate.company-profile.report-projection-worker.lock-at-least-for:100ms}",
        lockAtMostFor = "\${mate.company-profile.report-projection-worker.lock-at-most-for:1m}",
    )
    fun process() {
        try {
            useCase.processNext()
        } catch (_: RuntimeException) {
            AppLog.error(
                log,
                "COMPANY_PROFILE_REPORT_PROJECTION_WORKER_FAILED",
                "회사 프로필 보고서 projection worker가 실패했습니다.",
            )
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(CompanyProfileReportProjectionScheduler::class.java)
    }
}
