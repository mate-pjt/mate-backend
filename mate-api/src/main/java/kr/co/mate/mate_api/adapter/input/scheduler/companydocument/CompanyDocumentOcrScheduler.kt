package kr.co.mate.mate_api.adapter.input.scheduler.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.ProcessCompanyDocumentOcrUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 한 tick에 job 한 건만 처리해 OCR CPU·memory 사용량과 DB claim 경쟁을 제한한다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.company-document.ocr",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class CompanyDocumentOcrScheduler(
    private val useCase: ProcessCompanyDocumentOcrUseCase,
) {
    @Scheduled(fixedDelayString = "\${mate.company-document.ocr.fixed-delay:1s}")
    @SchedulerLock(
        name = "companyDocumentOcrWorkerLock",
        lockAtLeastFor = "\${mate.company-document.ocr.lock-at-least-for:100ms}",
        lockAtMostFor = "\${mate.company-document.ocr.lock-at-most-for:1m}",
    )
    fun process() {
        try {
            useCase.processNext()
        } catch (exception: RuntimeException) {
            AppLog.error(log, "COMPANY_DOCUMENT_OCR_WORKER_FAILED", "회사 문서 OCR worker가 실패했습니다.", exception)
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(CompanyDocumentOcrScheduler::class.java)
    }
}
