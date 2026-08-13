package kr.co.mate.mate_api.adapter.input.scheduler.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.ProcessAccountBusinessConnectionEnrichmentUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 한 tick에 번호-only connection 한 건만 나라장터로 보강한다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.account-business-connection.enrichment-job",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class AccountBusinessConnectionEnrichmentScheduler(
    private val useCase: ProcessAccountBusinessConnectionEnrichmentUseCase,
) {
    @Scheduled(fixedDelayString = "\${mate.account-business-connection.enrichment-job.fixed-delay:1s}")
    @SchedulerLock(
        name = "accountBusinessConnectionEnrichmentWorkerLock",
        lockAtLeastFor = "\${mate.account-business-connection.enrichment-job.lock-at-least-for:100ms}",
        lockAtMostFor = "\${mate.account-business-connection.enrichment-job.lock-at-most-for:6m}",
    )
    fun process() {
        try {
            useCase.processNext()
        } catch (exception: RuntimeException) {
            AppLog.error(
                log,
                "ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_WORKER_FAILED",
                "사업자 연결 나라장터 보강 worker가 실패했습니다.",
                exception,
            )
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(AccountBusinessConnectionEnrichmentScheduler::class.java)
    }
}
