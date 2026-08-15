package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTerminalResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualStaleRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemTargetSummary
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobReadinessResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BidNoticePurchaseItemManualCollectionRecoveryServiceTest {
    @Test
    @DisplayName("PENDING 재제출은 50건 snapshot을 모두 시도하고 개별 제출 실패를 다음 주기로 남긴다")
    fun triggerRecovery_attemptsEveryPendingRequestAndSwallowsIndividualFailure() {
        val manual = mock(BidNoticePurchaseItemManualCollectionPort::class.java)
        val coordinator = mock(BidNoticePurchaseItemManualTriggerCoordinator::class.java)
        `when`(manual.findTriggerCandidateIds(NOW, NOW.minusMinutes(5), 50)).thenReturn(listOf(1L, 2L, 3L))
        `when`(coordinator.submit(1L)).thenReturn(true)
        `when`(coordinator.submit(2L)).thenThrow(IllegalStateException("DB unavailable"))
        `when`(coordinator.submit(3L)).thenReturn(true)

        val count = BidNoticePurchaseItemManualCollectionTriggerRecoveryService(manual, coordinator, CLOCK).recoverPendingTriggers()

        assertThat(count).isEqualTo(3)
        verify(coordinator).submit(1L)
        verify(coordinator).submit(2L)
        verify(coordinator).submit(3L)
    }

    @Test
    @DisplayName("오래된 PROCESSING 후보 조회는 정확히 30분 경계와 100건 상한을 사용한다")
    fun processingRecovery_queriesStaleBoundary() {
        val manual = mock(BidNoticePurchaseItemManualCollectionPort::class.java)
        val transaction = mock(BidNoticePurchaseItemManualCollectionProcessingRecoveryTransaction::class.java)
        `when`(manual.findStaleProcessing(NOW.minusMinutes(30), 100)).thenReturn(emptyList())

        val count = BidNoticePurchaseItemManualCollectionProcessingRecoveryService(manual, transaction, CLOCK).recoverStaleProcessing()

        assertThat(count).isZero()
        verify(manual).findStaleProcessing(NOW.minusMinutes(30), 100)
    }

    @Test
    @DisplayName("stale token 또는 이미 바뀐 상태의 후보는 어떤 terminal 상태도 쓰지 않는다")
    fun transaction_staleOwnership_skipsWrites() {
        val fixture = Fixture(record().copy(processingToken = UUID.randomUUID()))

        fixture.transaction.recoverStaleProcessing(CANDIDATE)

        verify(fixture.readiness, never()).findReadiness(readinessQuery())
        assertThat(fixture.completed).isEmpty()
        assertThat(fixture.failed).isEmpty()
    }

    @Test
    @DisplayName("pending Job은 처리권을 유지하고 최종 실패 Job은 현재 token으로 수동 요청을 실패시킨다")
    fun transaction_pendingAndFailedJobs_chooseSafeTerminalPath() {
        val pending = Fixture(record(), readiness(pending = 1))
        pending.transaction.recoverStaleProcessing(CANDIDATE)
        assertThat(pending.completed).isEmpty()
        assertThat(pending.failed).isEmpty()

        val failed = Fixture(record(), readiness(failed = 1))
        failed.transaction.recoverStaleProcessing(CANDIDATE)
        assertThat(failed.failed.single().manualProcessingToken).isEqualTo(TOKEN)
        verify(failed.manual, never()).recoverPending(REQUEST_ID, TOKEN, NOW)
    }

    @Test
    @DisplayName("모든 Job이 terminal이면 target 결과에 따라 완료하거나 같은 token으로 PENDING 복구한다")
    fun transaction_terminalJobs_completesResolvedAndRetriesMissing() {
        val resolved = Fixture(record())
        `when`(resolved.collection.findSummary(RUN_ID)).thenReturn(PurchaseItemTargetSummary(1, 1, 0))
        resolved.transaction.recoverStaleProcessing(CANDIDATE)
        assertThat(resolved.completed.single().manualProcessingToken).isEqualTo(TOKEN)

        val missing = Fixture(record())
        `when`(missing.collection.findSummary(RUN_ID)).thenReturn(PurchaseItemTargetSummary(1, 0, 0))
        `when`(missing.manual.recoverPending(REQUEST_ID, TOKEN, NOW)).thenReturn(true)
        assertThatCode { missing.transaction.recoverStaleProcessing(CANDIDATE) }.doesNotThrowAnyException()
        verify(missing.manual).recoverPending(REQUEST_ID, TOKEN, NOW)
    }

    private class Fixture(
        locked: PurchaseItemManualCollectionRecord?,
        state: NaraSourcePayloadJobReadinessResult = readiness(),
    ) {
        val manual = mock(BidNoticePurchaseItemManualCollectionPort::class.java)
        val collection = mock(BidNoticePurchaseItemCollectionPort::class.java)
        val readiness = mock(NaraSourcePayloadJobReadinessPort::class.java)
        val completed = mutableListOf<BidNoticePurchaseItemManualCollectionCompleteCommand>()
        val failed = mutableListOf<BidNoticePurchaseItemManualCollectionFailureCommand>()
        val transaction =
            BidNoticePurchaseItemManualCollectionProcessingRecoveryTransaction(
                manual,
                collection,
                readiness,
                { command ->
                    completed += command
                    terminal(BidNoticePurchaseItemManualCollectionStatus.SUCCEEDED)
                },
                { command ->
                    failed += command
                    terminal(BidNoticePurchaseItemManualCollectionStatus.FAILED)
                },
                CLOCK,
            )

        init {
            `when`(manual.findByIdForUpdate(REQUEST_ID)).thenReturn(locked)
            `when`(readiness.findReadiness(readinessQuery())).thenReturn(state)
        }
    }

    private companion object {
        const val REQUEST_ID = 11L
        const val RUN_ID = 71L
        val TOKEN: UUID = UUID.fromString("00000000-0000-0000-0000-000000000071")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-07T10:00:00Z")
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), ZoneOffset.UTC)
        val CANDIDATE = PurchaseItemManualStaleRecord(REQUEST_ID, TOKEN)

        fun record() =
            PurchaseItemManualCollectionRecord(
                REQUEST_ID,
                UUID.randomUUID(),
                "key",
                9L,
                "20260801",
                "00",
                BidType.GOODS,
                BidNoticePurchaseItemManualCollectionStatus.PROCESSING,
                RUN_ID,
                13L,
                "direct-key",
                TOKEN,
                NOW.minusHours(1),
                null,
                null,
                null,
                NOW.minusHours(2),
                requestedByPrincipal = "test-operator",
                requestedByOperatorId = null,
            )

        fun readiness(
            pending: Long = 0,
            failed: Long = 0,
        ) = NaraSourcePayloadJobReadinessResult(
            1,
            pending,
            if (pending + failed == 0L) 1 else 0,
            0,
            failed,
            if (pending == 0L) 1 else 0,
            1,
            failedItemCount = 0,
        )

        fun readinessQuery() = NaraSourcePayloadJobReadinessQuery(RUN_ID, NaraCollectionRunOperation.PURCHASE_ITEM)

        fun terminal(status: BidNoticePurchaseItemManualCollectionStatus) =
            BidNoticePurchaseItemManualCollectionTerminalResult(
                REQUEST_ID,
                status,
                RUN_ID,
                NaraCollectionRunOperation.PURCHASE_ITEM,
                if (status == BidNoticePurchaseItemManualCollectionStatus.FAILED) {
                    NaraCollectionRunOperationStatus.FAILED
                } else {
                    NaraCollectionRunOperationStatus.COMPLETED
                },
                false,
            )
    }
}
