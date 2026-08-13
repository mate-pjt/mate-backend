package kr.co.mate.mate_api.adapter.input.scheduler.businessverification

import kr.co.mate.mate_api.application.port.input.companyregistration.ProcessBusinessRegistrationVerificationUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 한 tick에 공식 검증 한 건만 처리해 외부 API rate limit과 DB lease 경쟁을 제한한다. */
@Component
@ConditionalOnProperty(
    prefix = "mate.business-verification.job",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class BusinessRegistrationVerificationScheduler(
    private val useCase: ProcessBusinessRegistrationVerificationUseCase,
) {
    @Scheduled(fixedDelayString = "\${mate.business-verification.job.fixed-delay:1s}")
    @SchedulerLock(
        name = "businessRegistrationVerificationWorkerLock",
        lockAtLeastFor = "\${mate.business-verification.job.lock-at-least-for:100ms}",
        lockAtMostFor = "\${mate.business-verification.job.lock-at-most-for:6m}",
    )
    fun process() {
        try {
            useCase.processNext()
        } catch (exception: RuntimeException) {
            AppLog.error(
                log,
                "BUSINESS_REGISTRATION_VERIFICATION_WORKER_FAILED",
                "사업자등록 공식 검증 worker가 실패했습니다.",
                exception,
            )
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(BusinessRegistrationVerificationScheduler::class.java)
    }
}
