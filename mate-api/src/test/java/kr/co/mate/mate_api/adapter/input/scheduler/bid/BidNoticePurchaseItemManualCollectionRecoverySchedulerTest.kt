package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.service.bid.purchaseitem.BidNoticePurchaseItemManualCollectionProcessingRecoveryService
import kr.co.mate.mate_api.application.service.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTriggerRecoveryService
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class BidNoticePurchaseItemManualCollectionRecoverySchedulerTest {
    @Test
    @DisplayName("scheduler는 PENDING과 stale PROCESSING recovery를 각각 한 번 실행한다")
    fun recoverySchedulers_delegateOnce() {
        val trigger = mock(BidNoticePurchaseItemManualCollectionTriggerRecoveryService::class.java)
        val processing = mock(BidNoticePurchaseItemManualCollectionProcessingRecoveryService::class.java)
        `when`(trigger.recoverPendingTriggers()).thenReturn(2)
        `when`(processing.recoverStaleProcessing()).thenReturn(1)
        val scheduler = BidNoticePurchaseItemManualCollectionRecoveryScheduler(trigger, processing)

        scheduler.recoverPendingTriggers()
        scheduler.recoverStaleProcessing()

        verify(trigger).recoverPendingTriggers()
        verify(processing).recoverStaleProcessing()
    }

    @Test
    @DisplayName("한 recovery 주기의 예외는 scheduler 밖으로 전파되지 않아 다음 주기 실행을 보존한다")
    fun recoverySchedulers_swallowCycleFailure() {
        val trigger = mock(BidNoticePurchaseItemManualCollectionTriggerRecoveryService::class.java)
        val processing = mock(BidNoticePurchaseItemManualCollectionProcessingRecoveryService::class.java)
        `when`(trigger.recoverPendingTriggers()).thenThrow(IllegalStateException("database unavailable"))
        `when`(processing.recoverStaleProcessing()).thenThrow(IllegalStateException("database unavailable"))
        val scheduler = BidNoticePurchaseItemManualCollectionRecoveryScheduler(trigger, processing)

        assertThatCode { scheduler.recoverPendingTriggers() }.doesNotThrowAnyException()
        assertThatCode { scheduler.recoverStaleProcessing() }.doesNotThrowAnyException()
    }
}
