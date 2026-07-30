package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountManualCollectionRecoveryService
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 오래된 수동 수집 처리권을 Job 상태에 맞춰 주기적으로 정합화한다. */
@Component
class BidNoticeBaseAmountManualCollectionRecoveryScheduler(
    private val recoveryService: BidNoticeBaseAmountManualCollectionRecoveryService,
) {
    @Scheduled(fixedDelayString = "\${mate.base-amount-manual.recovery-fixed-delay:5m}")
    @SchedulerLock(
        name = "bidNoticeBaseAmountManualCollectionRecoveryLock",
        lockAtLeastFor = "\${mate.base-amount-manual.recovery-lock-at-least-for:5s}",
        lockAtMostFor = "\${mate.base-amount-manual.recovery-lock-at-most-for:5m}",
    )
    fun recover() {
        try {
            val candidateCount = recoveryService.recover()
            if (candidateCount > 0) {
                AppLog.info(
                    log,
                    "BASE_AMOUNT_MANUAL_COLLECTION_RECOVERY_COMPLETED",
                    "stale 수동 수집 요청 정합화를 마쳤습니다. candidateCount=$candidateCount",
                )
            }
        } catch (exception: RuntimeException) {
            AppLog.error(
                log,
                "BASE_AMOUNT_MANUAL_COLLECTION_RECOVERY_FAILED",
                "stale 수동 수집 요청 정합화에 실패했습니다.",
                exception,
            )
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeBaseAmountManualCollectionRecoveryScheduler::class.java)
    }
}
