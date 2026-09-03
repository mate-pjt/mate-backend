package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationFailureSaveResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTriggerPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerPermanentException
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerTransientException
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualTriggerSubmission
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualTriggerStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BidNoticePurchaseItemManualTriggerCoordinatorTest {
    @Test
    @DisplayName("coordinator는 HTTP 성공, transient, permanent를 서로 다른 DB 전이로 확정한다")
    fun submit_classifiesExternalResultOutsideClaimTransaction() {
        listOf(Result.SUCCESS, Result.TRANSIENT, Result.PERMANENT).forEach { result ->
            val transaction = mock(BidNoticePurchaseItemManualTriggerTransaction::class.java)
            val trigger =
                BidNoticePurchaseItemManualCollectionTriggerPort { requestId, generation ->
                    assertThat(requestId).isEqualTo(REQUEST_ID)
                    assertThat(generation).isEqualTo(GENERATION)
                    when (result) {
                        Result.SUCCESS -> Unit
                        Result.TRANSIENT -> throw ManualCollectionTriggerTransientException("timeout", RuntimeException())
                        Result.PERMANENT -> throw ManualCollectionTriggerPermanentException(403, "forbidden", RuntimeException())
                    }
                }
            `when`(transaction.claim(REQUEST_ID, NOW)).thenReturn(SUBMISSION)
            val coordinator = BidNoticePurchaseItemManualTriggerCoordinator(transaction, trigger, CLOCK)

            assertThat(coordinator.submit(REQUEST_ID)).isTrue()

            when (result) {
                Result.SUCCESS -> verify(transaction).markSubmitted(SUBMISSION, NOW)
                Result.TRANSIENT -> verify(transaction).markTransientFailure(SUBMISSION, NOW, NOW.plusMinutes(1))
                Result.PERMANENT -> verify(transaction).markPermanentFailure(SUBMISSION, 403, NOW)
            }
        }
    }

    @Test
    @DisplayName("영구 거부는 manual request를 먼저 잠근 뒤 Run operation과 현재 submission을 실패 처리한다")
    fun permanentFailure_locksManualBeforeRunAndCurrentSubmissionUpdate() {
        val manual = mock(BidNoticePurchaseItemManualCollectionPort::class.java)
        val run = mock(NaraCollectionRunOperationPublicationCoordinator::class.java)
        val record = record()
        val command =
            NaraCollectionRunOperationFailureSaveCommand(
                RUN_ID,
                NaraCollectionRunOperation.PURCHASE_ITEM,
                "AIRFLOW_TRIGGER_REJECTED_403",
                "Airflow가 구매품목 수동 DAG 제출을 영구 거부했습니다. status=403",
                NOW,
            )
        `when`(manual.findByIdForUpdate(REQUEST_ID)).thenReturn(record)
        `when`(run.failAndProject(command)).thenReturn(
            NaraCollectionRunOperationFailureSaveResult(
                RUN_ID,
                NaraCollectionRunStatus.FAILED,
                NaraCollectionRunOperation.PURCHASE_ITEM,
                NaraCollectionRunOperationStatus.FAILED,
                emptyList(),
                emptyList(),
                false,
            ),
        )
        `when`(
            manual.markTriggerPermanentFailure(
                SUBMISSION,
                command.errorCode,
                command.errorMessage,
                NOW,
            ),
        ).thenReturn(true)

        BidNoticePurchaseItemManualTriggerTransaction(manual, run, mock(AdminAuditEventRecorder::class.java))
            .markPermanentFailure(SUBMISSION, 403, NOW)

        inOrder(manual, run).apply {
            verify(manual).findByIdForUpdate(REQUEST_ID)
            verify(run).failAndProject(command)
            verify(manual).markTriggerPermanentFailure(SUBMISSION, command.errorCode, command.errorMessage, NOW)
        }
    }

    @Test
    @DisplayName("현재 submission token이 아니면 영구 거부 callback은 Run을 변경하지 않는다")
    fun permanentFailure_staleSubmissionDoesNothing() {
        val manual = mock(BidNoticePurchaseItemManualCollectionPort::class.java)
        val run = mock(NaraCollectionRunOperationPublicationCoordinator::class.java)
        `when`(manual.findByIdForUpdate(REQUEST_ID)).thenReturn(record().copy(triggerSubmissionToken = UUID.randomUUID()))

        BidNoticePurchaseItemManualTriggerTransaction(manual, run, mock(AdminAuditEventRecorder::class.java))
            .markPermanentFailure(SUBMISSION, 400, NOW)

        verify(manual).findByIdForUpdate(REQUEST_ID)
        verifyNoMoreInteractions(manual)
        verifyNoInteractions(run)
    }

    private enum class Result { SUCCESS, TRANSIENT, PERMANENT }

    private companion object {
        const val REQUEST_ID = 11L
        const val RUN_ID = 71L
        const val GENERATION = 2L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-07T10:00:00Z")
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), ZoneOffset.UTC)
        val SUBMISSION_TOKEN: UUID = UUID.fromString("00000000-0000-0000-0000-000000000072")
        val SUBMISSION = PurchaseItemManualTriggerSubmission(REQUEST_ID, GENERATION, 1, SUBMISSION_TOKEN)

        fun record() =
            PurchaseItemManualCollectionRecord(
                REQUEST_ID,
                UUID.randomUUID(),
                "key",
                9L,
                "20260801",
                "00",
                BidType.GOODS,
                BidNoticePurchaseItemManualCollectionStatus.PENDING,
                RUN_ID,
                13L,
                "direct-key",
                null,
                null,
                null,
                null,
                null,
                NOW.minusHours(1),
                GENERATION,
                1,
                BidNoticePurchaseItemManualTriggerStatus.SUBMITTING,
                SUBMISSION_TOKEN,
                NOW.minusMinutes(1),
                null,
                "test-operator",
                null,
            )
    }
}
