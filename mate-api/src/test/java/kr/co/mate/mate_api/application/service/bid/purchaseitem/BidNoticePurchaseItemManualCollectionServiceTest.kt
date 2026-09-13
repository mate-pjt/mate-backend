package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureOrigin
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditFailureReason
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationCompleteSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationFailureSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualNotice
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemAppliedResult
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.adminaudit.toAdminAuditContext
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemApplyResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualTriggerStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemTargetOutcome
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.RuntimeFeatureErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.context.ApplicationEventPublisher
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BidNoticePurchaseItemManualCollectionServiceTest {
    private val manualPort = mock(BidNoticePurchaseItemManualCollectionPort::class.java)
    private val collectionPort = mock(BidNoticePurchaseItemCollectionPort::class.java)
    private val runPort = mock(NaraCollectionRunPort::class.java)
    private val operationPublicationCoordinator = mock(NaraCollectionRunOperationPublicationCoordinator::class.java)
    private val auditRecorder = mock(AdminAuditEventRecorder::class.java)
    private val eventPublisher = mock(ApplicationEventPublisher::class.java)
    private val service =
        BidNoticePurchaseItemManualCollectionService(
            manualPort,
            collectionPort,
            runPort,
            operationPublicationCoordinator,
            auditRecorder,
            eventPublisher,
            CLOCK,
            ManualCollectionAvailabilityPort {},
        )

    @Test
    fun create_disabledEnvironment_rejectsBeforeAnyDatabaseOrEventInteraction() {
        val disabled =
            BidNoticePurchaseItemManualCollectionService(
                manualPort,
                collectionPort,
                runPort,
                operationPublicationCoordinator,
                auditRecorder,
                eventPublisher,
                CLOCK,
                ManualCollectionAvailabilityPort { throw MateException(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED) },
            )

        assertThatThrownBy { disabled.create(createCommand()) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED)
            }
        verifyNoInteractions(manualPort, collectionPort, runPort, operationPublicationCoordinator, auditRecorder, eventPublisher)
    }

    @Test
    @DisplayName("신규 물품 공고 요청은 독립 Run과 target을 만들고 감사·비동기 이벤트를 남긴다")
    fun create_newGoodsNotice_createsRunTargetAndRequest() {
        `when`(manualPort.lockNotice(17L)).thenReturn(notice(17L, BidType.GOODS))
        `when`(runPort.saveIfAbsent(anyRunSaveCommand())).thenReturn(runSaveResult())
        `when`(collectionPort.createManualTarget(101L, 17L, NOW)).thenReturn(target())
        `when`(manualPort.insert(anyInsertCommand())).thenReturn(record())

        val result = service.create(createCommand())

        assertThat(result.requestId).isEqualTo(41L)
        assertThat(result.collectionRunId).isEqualTo(101L)
        assertThat(result.collectionTargetId).isEqualTo(301L)
        assertThat(result.duplicate).isFalse()
        verify(auditRecorder).recordAccepted(record().toAdminAuditContext(), NOW)
        verify(eventPublisher).publishEvent(anyEventObject())
    }

    @Test
    @DisplayName("같은 idempotencyKey는 같은 공고에만 멱등 성공하고 다른 공고 재사용은 충돌한다")
    fun create_existingIdempotencyKey_enforcesLogicalIdentity() {
        `when`(manualPort.findByIdempotencyKey("purchase-item-17")).thenReturn(record())

        val duplicate = service.create(createCommand())

        assertThat(duplicate.duplicate).isTrue()
        verify(auditRecorder).recordAccepted(record().toAdminAuditContext(), NOW)

        assertThatThrownBy { service.create(createCommand(bidNoticeId = 18L)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
            }
    }

    @Test
    @DisplayName("같은 공고의 활성 요청은 새 Run을 만들지 않고 기존 요청을 반환한다")
    fun create_activeRequest_returnsDuplicateWithoutRunCreation() {
        `when`(manualPort.lockNotice(17L)).thenReturn(notice(17L, BidType.GOODS))
        `when`(manualPort.findActive(17L)).thenReturn(record())

        val result = service.create(createCommand())

        assertThat(result.duplicate).isTrue()
        verifyNoInteractions(collectionPort, runPort, operationPublicationCoordinator, eventPublisher)
    }

    @Test
    @DisplayName("용역 공고의 구매품목 수동 수집은 실제 명령 경계에서도 거부한다")
    fun create_serviceNotice_rejectsBeforeRunCreation() {
        `when`(manualPort.lockNotice(17L)).thenReturn(notice(17L, BidType.SERVICE))

        assertThatThrownBy { service.create(createCommand()) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        verifyNoInteractions(collectionPort, runPort, operationPublicationCoordinator, auditRecorder, eventPublisher)
    }

    @Test
    @DisplayName("생성 입력은 DB 잠금 전에 key·공고·요청자 identity를 검증한다")
    fun create_invalidIdentity_rejectsBeforePorts() {
        listOf(
            createCommand(idempotencyKey = " "),
            createCommand(bidNoticeId = 0L),
            createCommand(principal = " "),
            createCommand(operatorId = 0L),
        ).forEach { command ->
            assertThatThrownBy { service.create(command) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
        verifyNoInteractions(manualPort, collectionPort, runPort, operationPublicationCoordinator, auditRecorder, eventPublisher)
    }

    @Test
    @DisplayName("claim은 현재 generation의 요청만 token 소유권과 직접 호출 계약으로 반환한다")
    fun claim_currentGeneration_returnsOwnedExecution() {
        `when`(manualPort.claim(org.mockito.ArgumentMatchers.eq(41L), org.mockito.ArgumentMatchers.eq(2L), anyUuid(), eqNow()))
            .thenReturn(
                record(
                    status = BidNoticePurchaseItemManualCollectionStatus.PROCESSING,
                    businessType = BidType.SERVICE,
                    triggerGeneration = 2L,
                ),
            )

        val claimed = service.claim(41L, 2L)

        assertThat(claimed.claimed).isTrue()
        assertThat(claimed.sourceOperation?.name).isEqualTo("SERVICE")
        assertThat(claimed.processingToken).isEqualTo(TOKEN)
        assertThat(service.claim(42L, 2L).claimed).isFalse()
        assertThatThrownBy { service.claim(0L, 1L) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }

    @Test
    @DisplayName("완료 callback은 적용된 빈 결과를 NO_DATA로 확정하고 token으로 저장한다")
    fun complete_appliedNoRows_completesAsNoData() {
        `when`(manualPort.findByIdForUpdate(41L)).thenReturn(record(status = BidNoticePurchaseItemManualCollectionStatus.PROCESSING))
        `when`(operationPublicationCoordinator.completeAndProject(anyCompleteOperationCommand())).thenReturn(completeRunResult())
        `when`(collectionPort.findAppliedResult(301L))
            .thenReturn(PurchaseItemAppliedResult(BidNoticePurchaseItemApplyResult.APPLIED, BidNoticeEnrichmentStatus.NO_ROWS, null, null))
        `when`(manualPort.complete(anyCompleteCommand())).thenReturn(true)

        val result = service.complete(BidNoticePurchaseItemManualCollectionCompleteCommand(41L, TOKEN))

        assertThat(result.status).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.NO_DATA)
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        verify(
            auditRecorder,
        ).recordTerminal(
            record(status = BidNoticePurchaseItemManualCollectionStatus.PROCESSING).toAdminAuditContext(),
            AdminAuditResult.COMPLETED,
            null,
            NOW,
        )
    }

    @Test
    @DisplayName("operation 또는 적용 결과가 실패하면 성공 callback도 수동 요청을 FAILED로 확정한다")
    fun complete_failedCollectionResult_marksRequestFailed() {
        `when`(manualPort.findByIdForUpdate(41L)).thenReturn(record(status = BidNoticePurchaseItemManualCollectionStatus.PROCESSING))
        `when`(operationPublicationCoordinator.completeAndProject(anyCompleteOperationCommand()))
            .thenReturn(completeRunResult(operationStatus = NaraCollectionRunOperationStatus.PARTIALLY_FAILED))
        `when`(collectionPort.findAppliedResult(301L))
            .thenReturn(
                PurchaseItemAppliedResult(
                    BidNoticePurchaseItemApplyResult.FAILED_RETAINED,
                    BidNoticeEnrichmentStatus.FETCH_FAILED,
                    "EXT",
                    "외부 실패",
                ),
            )
        `when`(manualPort.fail(anyFailCommand())).thenReturn(true)

        val result = service.complete(BidNoticePurchaseItemManualCollectionCompleteCommand(41L, TOKEN))

        assertThat(result.status).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.FAILED)
        verify(manualPort).fail(anyFailCommand())
        verify(auditRecorder).recordTerminal(
            record(status = BidNoticePurchaseItemManualCollectionStatus.PROCESSING).toAdminAuditContext(),
            AdminAuditResult.FAILED,
            AdminAuditFailureReason.COLLECTION_RESULT_FAILED,
            NOW,
        )
    }

    @Test
    @DisplayName("실패 callback은 Run과 요청을 같은 오류 identity로 실패 확정한다")
    fun fail_processingRequest_failsRunAndRequest() {
        `when`(manualPort.findByIdForUpdate(41L)).thenReturn(record(status = BidNoticePurchaseItemManualCollectionStatus.PROCESSING))
        `when`(operationPublicationCoordinator.failAndProject(anyFailureOperationCommand())).thenReturn(failureRunResult())
        `when`(manualPort.fail(anyFailCommand())).thenReturn(true)

        val result =
            service.fail(
                BidNoticePurchaseItemManualCollectionFailureCommand(
                    41L,
                    TOKEN,
                    "NARA_TIMEOUT",
                    " 나라장터 timeout ",
                    BidNoticePurchaseItemManualCollectionFailureOrigin.SOURCE_JOB_RECOVERY,
                ),
            )

        assertThat(result.status).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.FAILED)
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        verify(operationPublicationCoordinator).failAndProject(anyFailureOperationCommand())
    }

    @Test
    @DisplayName("terminal callback은 처리 token과 상태를 검증하고 동일 결과만 멱등 허용한다")
    fun terminalCallbacks_enforceTokenStateAndDirection() {
        val terminalAt = NOW.minusMinutes(5)
        `when`(manualPort.findByIdForUpdate(41L))
            .thenReturn(record(status = BidNoticePurchaseItemManualCollectionStatus.NO_DATA, completedAt = terminalAt))
        `when`(operationPublicationCoordinator.completeAndProject(anyCompleteOperationCommand()))
            .thenReturn(completeRunResult().copy(duplicate = true))

        val duplicate = service.complete(BidNoticePurchaseItemManualCollectionCompleteCommand(41L, TOKEN))

        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.status).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.NO_DATA)
        val replay = ArgumentCaptor.forClass(NaraCollectionRunOperationCompleteSaveCommand::class.java)
        verify(operationPublicationCoordinator).completeAndProject(replay.capture() ?: fallbackCompleteOperationCommand())
        assertThat(replay.value.collectionRunId).isEqualTo(101L)
        assertThat(replay.value.operation).isEqualTo(NaraCollectionRunOperation.PURCHASE_ITEM)
        assertThat(replay.value.completedAt).isEqualTo(terminalAt)
        verify(manualPort, never()).complete(anyCompleteCommand())
        verify(manualPort, never()).fail(anyFailCommand())
        verify(collectionPort, never()).findAppliedResult(301L)

        `when`(manualPort.findByIdForUpdate(42L))
            .thenReturn(record(requestId = 42L, status = BidNoticePurchaseItemManualCollectionStatus.PENDING))
        assertThatThrownBy { service.complete(BidNoticePurchaseItemManualCollectionCompleteCommand(42L, TOKEN)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
            }

        `when`(manualPort.findByIdForUpdate(43L))
            .thenReturn(record(requestId = 43L, status = BidNoticePurchaseItemManualCollectionStatus.PROCESSING, token = UUID.randomUUID()))
        assertThatThrownBy { service.complete(BidNoticePurchaseItemManualCollectionCompleteCommand(43L, TOKEN)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
            }
    }

    @Test
    @DisplayName("FAILED terminal callback replay는 저장된 실패 identity와 시각으로 projection만 복구한다")
    fun fail_terminalRequest_replaysPublicationWithoutManualRewrite() {
        val terminalAt = NOW.minusMinutes(7)
        `when`(manualPort.findByIdForUpdate(41L))
            .thenReturn(
                record(
                    status = BidNoticePurchaseItemManualCollectionStatus.FAILED,
                    completedAt = terminalAt,
                    lastErrorCode = "ORIGINAL_FAILURE",
                    lastErrorMessage = "원래 실패",
                ),
            )
        `when`(operationPublicationCoordinator.failAndProject(anyFailureOperationCommand()))
            .thenReturn(failureRunResult().copy(duplicate = true))

        val result =
            service.fail(
                BidNoticePurchaseItemManualCollectionFailureCommand(
                    41L,
                    TOKEN,
                    "REPLAY_FAILURE",
                    "재전송 실패",
                ),
            )

        assertThat(result.duplicate).isTrue()
        assertThat(result.status).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.FAILED)
        val replay = ArgumentCaptor.forClass(NaraCollectionRunOperationFailureSaveCommand::class.java)
        verify(operationPublicationCoordinator).failAndProject(replay.capture() ?: fallbackFailureOperationCommand())
        assertThat(replay.value.collectionRunId).isEqualTo(101L)
        assertThat(replay.value.operation).isEqualTo(NaraCollectionRunOperation.PURCHASE_ITEM)
        assertThat(replay.value.errorCode).isEqualTo("ORIGINAL_FAILURE")
        assertThat(replay.value.errorMessage).isEqualTo("원래 실패")
        assertThat(replay.value.failedAt).isEqualTo(terminalAt)
        verify(manualPort, never()).complete(anyCompleteCommand())
        verify(manualPort, never()).fail(anyFailCommand())
    }

    @Test
    @DisplayName("실패 callback의 오류 코드는 안전한 형식이고 메시지는 제한 길이여야 한다")
    fun fail_invalidErrorIdentity_rejectsBeforeLock() {
        listOf(
            BidNoticePurchaseItemManualCollectionFailureCommand(41L, TOKEN, "bad code", "오류"),
            BidNoticePurchaseItemManualCollectionFailureCommand(41L, TOKEN, "VALID_CODE", " "),
        ).forEach { command ->
            assertThatThrownBy { service.fail(command) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
        verifyNoInteractions(manualPort)
    }

    private fun createCommand(
        idempotencyKey: String = "purchase-item-17",
        bidNoticeId: Long = 17L,
        principal: String = "admin@example.com",
        operatorId: Long? = 1L,
    ) = BidNoticePurchaseItemManualCollectionCreateCommand(idempotencyKey, bidNoticeId, principal, operatorId)

    private fun notice(
        id: Long,
        type: BidType,
    ) = PurchaseItemManualNotice(id, "R26BK000017", "000", type, NOW.minusDays(1))

    private fun record(
        requestId: Long = 41L,
        status: BidNoticePurchaseItemManualCollectionStatus = BidNoticePurchaseItemManualCollectionStatus.PENDING,
        businessType: BidType = BidType.GOODS,
        token: UUID? = TOKEN,
        completedAt: OffsetDateTime? = null,
        lastErrorCode: String? = null,
        lastErrorMessage: String? = null,
        triggerGeneration: Long = 1L,
    ) = PurchaseItemManualCollectionRecord(
        requestId = requestId,
        manualExecutionId = EXECUTION_ID,
        idempotencyKey = "purchase-item-17",
        bidNoticeId = 17L,
        bidNtceNo = "R26BK000017",
        bidNtceOrd = "000",
        businessType = businessType,
        status = status,
        collectionRunId = 101L,
        collectionTargetId = 301L,
        directRequestKey = "NARA:PURCHASE_ITEM:17",
        processingToken = token,
        processingStartedAt = if (status == BidNoticePurchaseItemManualCollectionStatus.PROCESSING) NOW else null,
        completedAt = completedAt,
        lastErrorCode = lastErrorCode,
        lastErrorMessage = lastErrorMessage,
        createdAt = NOW,
        triggerGeneration = triggerGeneration,
        triggerAttemptCount = 1,
        triggerStatus = BidNoticePurchaseItemManualTriggerStatus.SUBMITTED,
        requestedByPrincipal = "admin@example.com",
        requestedByOperatorId = 1L,
    )

    private fun runSaveResult() =
        NaraCollectionRunSaveResult(
            101L,
            "NARA:PURCHASE_ITEM:MANUAL:$EXECUTION_ID",
            NaraCollectionRunStatus.RUNNING,
            listOf(
                NaraCollectionRunOperationSaveResult(NaraCollectionRunOperation.PURCHASE_ITEM, NaraCollectionRunOperationStatus.PENDING),
            ),
            false,
        )

    private fun target() =
        PurchaseItemTargetRecord(
            301L,
            101L,
            17L,
            "R26BK000017",
            "000",
            BidType.GOODS,
            "NARA:PURCHASE_ITEM:17",
            BidNoticePurchaseItemTargetOutcome.PENDING,
            1,
        )

    private fun completeRunResult(operationStatus: NaraCollectionRunOperationStatus = NaraCollectionRunOperationStatus.COMPLETED) =
        NaraCollectionRunOperationCompleteSaveResult(
            101L,
            if (operationStatus ==
                NaraCollectionRunOperationStatus.COMPLETED
            ) {
                NaraCollectionRunStatus.COMPLETED
            } else {
                NaraCollectionRunStatus.PARTIALLY_FAILED
            },
            NaraCollectionRunOperation.PURCHASE_ITEM,
            operationStatus,
            1,
            0,
            1,
            0,
            duplicate = false,
        )

    private fun failureRunResult() =
        NaraCollectionRunOperationFailureSaveResult(
            101L,
            NaraCollectionRunStatus.FAILED,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            NaraCollectionRunOperationStatus.FAILED,
            emptyList(),
            emptyList(),
            false,
        )

    private fun anyRunSaveCommand(): NaraCollectionRunSaveCommand =
        any(NaraCollectionRunSaveCommand::class.java) ?: NaraCollectionRunSaveCommand(
            "fallback",
            kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode.MANUAL_REPAIR,
            NOW,
            NOW,
            listOf(NaraCollectionRunOperation.PURCHASE_ITEM),
            NOW,
        )

    private fun anyInsertCommand(): PurchaseItemManualCollectionInsertCommand =
        any(PurchaseItemManualCollectionInsertCommand::class.java) ?: PurchaseItemManualCollectionInsertCommand(
            EXECUTION_ID,
            "fallback",
            1L,
            BidType.GOODS,
            1L,
            1L,
            "fallback",
            null,
            NOW,
        )

    private fun anyCompleteOperationCommand(): NaraCollectionRunOperationCompleteSaveCommand =
        any(NaraCollectionRunOperationCompleteSaveCommand::class.java) ?: fallbackCompleteOperationCommand()

    private fun fallbackCompleteOperationCommand() =
        NaraCollectionRunOperationCompleteSaveCommand(
            1L,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            NOW,
        )

    private fun anyFailureOperationCommand(): NaraCollectionRunOperationFailureSaveCommand =
        any(NaraCollectionRunOperationFailureSaveCommand::class.java) ?: fallbackFailureOperationCommand()

    private fun fallbackFailureOperationCommand() =
        NaraCollectionRunOperationFailureSaveCommand(
            1L,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            "FALLBACK",
            "fallback",
            NOW,
        )

    private fun anyCompleteCommand(): PurchaseItemManualCollectionCompleteCommand =
        any(PurchaseItemManualCollectionCompleteCommand::class.java) ?: PurchaseItemManualCollectionCompleteCommand(
            1L,
            TOKEN,
            BidNoticePurchaseItemManualCollectionStatus.SUCCEEDED,
            NOW,
        )

    private fun anyFailCommand(): PurchaseItemManualCollectionFailCommand =
        any(PurchaseItemManualCollectionFailCommand::class.java) ?: PurchaseItemManualCollectionFailCommand(
            1L,
            TOKEN,
            "FALLBACK",
            "fallback",
            NOW,
        )

    private fun anyUuid(): UUID = any(UUID::class.java) ?: TOKEN

    private fun eqNow(): OffsetDateTime = org.mockito.ArgumentMatchers.eq(NOW) ?: NOW

    private fun anyEventObject(): Any = any(Any::class.java) ?: Any()

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T00:00:00Z")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-13T00:00:00Z"), ZoneOffset.UTC)
        val TOKEN: UUID = UUID.fromString("00000000-0000-0000-0000-000000000041")
        val EXECUTION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000091")
    }
}
