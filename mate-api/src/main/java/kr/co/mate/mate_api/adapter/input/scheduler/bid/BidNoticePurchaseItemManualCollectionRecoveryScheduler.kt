package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.service.bid.purchaseitem.BidNoticePurchaseItemManualCollectionProcessingRecoveryService
import kr.co.mate.mate_api.application.service.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTriggerRecoveryService
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class BidNoticePurchaseItemManualCollectionRecoveryScheduler(
    private val triggerRecoveryService: BidNoticePurchaseItemManualCollectionTriggerRecoveryService,
    private val processingRecoveryService: BidNoticePurchaseItemManualCollectionProcessingRecoveryService,
) {
    private val log = LoggerFactory.getLogger(BidNoticePurchaseItemManualCollectionRecoveryScheduler::class.java)

    @Scheduled(fixedDelayString = "\${mate.purchase-item-manual.trigger-recovery-fixed-delay:1m}")
    @SchedulerLock(
        name = "bidNoticePurchaseItemManualCollectionTriggerRecoveryLock",
        lockAtLeastFor = "\${mate.purchase-item-manual.trigger-recovery-lock-at-least-for:5s}",
        lockAtMostFor = "\${mate.purchase-item-manual.trigger-recovery-lock-at-most-for:5m}",
    )
    fun recoverPendingTriggers() {
        try {
            val count = triggerRecoveryService.recoverPendingTriggers()
            if (count > 0) {
                AppLog.info(log, "PURCHASE_ITEM_MANUAL_TRIGGER_RECOVERY_COMPLETED", "구매품목 PENDING DAG 재제출을 마쳤습니다. candidateCount=$count")
            }
        } catch (exception: RuntimeException) {
            AppLog.error(log, "PURCHASE_ITEM_MANUAL_TRIGGER_RECOVERY_FAILED", "구매품목 PENDING DAG 재제출 조회에 실패했습니다.", exception)
        }
    }

    @Scheduled(fixedDelayString = "\${mate.purchase-item-manual.recovery-fixed-delay:5m}")
    @SchedulerLock(
        name = "bidNoticePurchaseItemManualCollectionRecoveryLock",
        lockAtLeastFor = "\${mate.purchase-item-manual.recovery-lock-at-least-for:5s}",
        lockAtMostFor = "\${mate.purchase-item-manual.recovery-lock-at-most-for:5m}",
    )
    fun recoverStaleProcessing() {
        try {
            val count = processingRecoveryService.recoverStaleProcessing()
            if (count > 0) {
                AppLog.info(log, "PURCHASE_ITEM_MANUAL_RECOVERY_COMPLETED", "구매품목 stale 수동 요청 정합화를 마쳤습니다. candidateCount=$count")
            }
        } catch (exception: RuntimeException) {
            AppLog.error(log, "PURCHASE_ITEM_MANUAL_RECOVERY_FAILED", "구매품목 stale 수동 요청 정합화에 실패했습니다.", exception)
        }
    }
}
