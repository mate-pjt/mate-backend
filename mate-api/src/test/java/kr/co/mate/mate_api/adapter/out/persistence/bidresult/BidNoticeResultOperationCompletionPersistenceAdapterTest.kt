package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOperationSnapshot
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPayloadSummary
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPhaseSnapshot
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultReadinessPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetOutcomeSummary
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStagePolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime

class BidNoticeResultOperationCompletionPersistenceAdapterTest {
    private val readiness = mock(BidNoticeResultReadinessPort::class.java)
    private val policy = mock(BidNoticeResultStagePolicy::class.java)
    private val store = mock(BidNoticeResultCompletionStore::class.java)
    private val coordinator = mock(BidNoticeResultRecheckCompletionCoordinator::class.java)
    private val adapter = BidNoticeResultOperationCompletionPersistenceAdapter(readiness, policy, store, coordinator)

    @Test
    fun `완료는 잠금 snapshot 판정 recheck 수렴 예약 해제 순으로 실행하고 집계를 반환한다`() {
        val snapshot = snapshot()
        val reservations = listOf(BidNoticeResultReservationRecord(1, 2, 3, 4))
        `when`(store.lockForCompletion(10, NOW)).thenReturn(reservations)
        `when`(readiness.findSnapshot(10)).thenReturn(snapshot)
        `when`(policy.completionStatus(snapshot)).thenReturn(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)

        val result = adapter.completeAfterOperationLock(10, NOW)

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(result.totalCount).isEqualTo(8)
        assertThat(result.fetchedCount).isEqualTo(6)
        assertThat(result.sourcePayloadCount).isEqualTo(6)
        assertThat(result.failedItemCount).isEqualTo(2)
        val order = inOrder(store, readiness, policy, coordinator)
        order.verify(store).lockForCompletion(10, NOW)
        order.verify(readiness).findSnapshot(10)
        order.verify(policy).completionStatus(snapshot)
        order.verify(coordinator).apply(10, reservations, NOW)
        order.verify(store).releaseReservations(reservations, NOW)
    }

    @Test
    fun `terminal 응답과 실패 복구는 활성 예약 검증 및 해제를 위임한다`() {
        val snapshot = snapshot()
        val reservations = listOf(BidNoticeResultReservationRecord(1, 2, 3, 4))
        `when`(readiness.findSnapshot(10)).thenReturn(snapshot)
        `when`(store.lockReservations(10)).thenReturn(reservations)

        val terminal = adapter.readTerminalCompletion(10, NaraCollectionRunOperationStatus.COMPLETED, 9, 8, 7)
        adapter.releaseReservationsAfterFailure(10, NOW)
        adapter.validateTerminalReservationsReleased(10)

        assertThat(terminal.totalCount).isEqualTo(9)
        assertThat(terminal.fetchedCount).isEqualTo(8)
        assertThat(terminal.sourcePayloadCount).isEqualTo(7)
        assertThat(terminal.failedItemCount).isEqualTo(2)
        verify(store).lockReservations(10)
        verify(store).releaseReservations(reservations, NOW)
        verify(store, org.mockito.Mockito.times(2)).validateReservationsReleased(10)
    }

    private fun snapshot() =
        BidNoticeResultOperationSnapshot(
            2,
            5,
            phase(targets(2, received = 1, failed = 1), payloads(source = 2, processed = 1, failed = 1)),
            phase(targets(5, received = 2, noData = 1, deleted = 1, failed = 1), payloads(source = 4, processed = 3, failed = 1)),
            payloads(source = 6, processed = 4, failed = 2),
            10,
            2,
            5,
            2,
            1,
            0,
        )

    private fun phase(
        targets: BidNoticeResultTargetOutcomeSummary,
        payloads: BidNoticeResultPayloadSummary,
    ) = BidNoticeResultPhaseSnapshot(targets, payloads)

    private fun targets(
        selected: Long,
        received: Long = 0,
        noData: Long = 0,
        failed: Long = 0,
        deleted: Long = 0,
    ) = BidNoticeResultTargetOutcomeSummary(selected, 0, received, noData, failed, deleted)

    private fun payloads(
        source: Long,
        processed: Long,
        failed: Long,
    ) = BidNoticeResultPayloadSummary(source, 0, processed, 0, failed)

    private companion object {
        val NOW = OffsetDateTime.parse("2026-08-12T06:00:00Z")
    }
}
