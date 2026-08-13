package kr.co.mate.mate_api.adapter.input.scheduler.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.ProcessCompanyDocumentObjectCleanupUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** OCR worker와 별도 lock·주기로 source, managed, promotion cleanup을 처리한다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.company-document.cleanup",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class CompanyDocumentObjectCleanupScheduler(
    private val useCase: ProcessCompanyDocumentObjectCleanupUseCase,
) {
    @Scheduled(fixedDelayString = "\${mate.company-document.cleanup.fixed-delay:1m}")
    @SchedulerLock(
        name = "companyDocumentObjectCleanupWorkerLock",
        lockAtLeastFor = "\${mate.company-document.cleanup.lock-at-least-for:100ms}",
        lockAtMostFor = "\${mate.company-document.cleanup.lock-at-most-for:15m}",
    )
    fun process() {
        try {
            useCase.processNext()
        } catch (_: RuntimeException) {
            AppLog.error(
                log,
                "COMPANY_DOCUMENT_OBJECT_CLEANUP_WORKER_FAILED",
                "회사 문서 object cleanup worker가 실패했습니다. sensitiveContext=[REDACTED]",
            )
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(CompanyDocumentObjectCleanupScheduler::class.java)
    }
}
