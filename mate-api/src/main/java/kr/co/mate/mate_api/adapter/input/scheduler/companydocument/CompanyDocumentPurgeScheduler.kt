package kr.co.mate.mate_api.adapter.input.scheduler.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.ProcessCompanyDocumentPurgeUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** ShedLock으로 중복 tick을 줄이고 실제 소유권은 DB purge lease에 맡긴다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.company-document.cleanup",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class CompanyDocumentPurgeScheduler(
    private val useCase: ProcessCompanyDocumentPurgeUseCase,
) {
    @Scheduled(fixedDelayString = "\${mate.company-document.cleanup.fixed-delay:1m}")
    @SchedulerLock(
        name = "companyDocumentPurgeWorkerLock",
        lockAtLeastFor = "\${mate.company-document.cleanup.lock-at-least-for:100ms}",
        lockAtMostFor = "\${mate.company-document.cleanup.lock-at-most-for:15m}",
    )
    fun process() {
        try {
            useCase.processNext()
        } catch (_: RuntimeException) {
            AppLog.error(
                log,
                "COMPANY_DOCUMENT_PURGE_WORKER_FAILED",
                "회사 문서 purge worker가 실패했습니다. sensitiveContext=[REDACTED]",
            )
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(CompanyDocumentPurgeScheduler::class.java)
    }
}
