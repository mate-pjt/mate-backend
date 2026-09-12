package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunOutcomeTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationFailureSaveResult
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.function.Consumer

class BidNoticeBaseAmountCollectionFailureReportServiceTest {
    private lateinit var recoveryPort: BidNoticeBaseAmountCollectionRecoveryPort
    private lateinit var manualPort: BidNoticeBaseAmountManualCollectionPort
    private lateinit var runTargetPort: BidNoticeBaseAmountCollectionRunTargetPort
    private lateinit var acceptancePort: NaraCollectionRunOperationAcceptancePort
    private lateinit var operationPublicationCoordinator: NaraCollectionRunOperationPublicationCoordinator
    private lateinit var technicalFailureService: BidNoticeBaseAmountTechnicalFailureService
    private lateinit var service: BidNoticeBaseAmountCollectionFailureReportService

    @BeforeEach
    fun setUp() {
        recoveryPort = mock(BidNoticeBaseAmountCollectionRecoveryPort::class.java)
        manualPort = mock(BidNoticeBaseAmountManualCollectionPort::class.java)
        runTargetPort = mock(BidNoticeBaseAmountCollectionRunTargetPort::class.java)
        acceptancePort = mock(NaraCollectionRunOperationAcceptancePort::class.java)
        operationPublicationCoordinator = mock(NaraCollectionRunOperationPublicationCoordinator::class.java)
        technicalFailureService = mock(BidNoticeBaseAmountTechnicalFailureService::class.java)
        service =
            BidNoticeBaseAmountCollectionFailureReportService(
                recoveryPort,
                manualPort,
                runTargetPort,
                acceptancePort,
                operationPublicationCoordinator,
                technicalFailureService,
                BidNoticeBaseAmountBusinessTypePolicy(),
                mock(AdminAuditEventRecorder::class.java),
                Clock.fixed(FAILED_AT.toInstant(), ZoneOffset.UTC),
                kr.co.mate.mate_api.application.service.bid.collectionrange
                    .ingestionOnlyFence(),
            )
        `when`(technicalFailureService.recordFailure(anyTechnicalCommand())).thenAnswer { invocation ->
            technicalResult(invocation.getArgument<BidNoticeBaseAmountTechnicalFailureCommand>(0).requestKey)
        }
        `when`(acceptancePort.lockForPayloadIngestion(COLLECTION_RUN_ID, NaraCollectionRunOperation.BASE_AMOUNT))
            .thenReturn(NaraCollectionRunOperationStatus.PENDING)
        `when`(runTargetPort.findTargetForUpdate(AUTOMATIC_REQUEST_KEY)).thenReturn(outcomeTarget())
        `when`(runTargetPort.linkExternalFailureEvent(AUTOMATIC_REQUEST_KEY, FAILURE_EVENT_ID, LINKED_AT)).thenReturn(true)
    }

    @DisplayName("자동 실패는 canonical requestKey와 활성 Run 문맥을 확인하고 기술 상태를 반환한다")
    @Test
    fun report_automaticValid_recordsTrimmedTechnicalFailure() {
        val command = automaticCommand()
        `when`(recoveryPort.existsAutomaticFailureContext(COLLECTION_RUN_ID, BID_NOTICE_ID)).thenReturn(true)

        val result = service.report(command)

        val captured = ArgumentCaptor.forClass(BidNoticeBaseAmountTechnicalFailureCommand::class.java)
        verify(technicalFailureService).recordFailure(captured.capture() ?: fallbackTechnicalCommand())
        assertThat(captured.value.errorCode).isEqualTo("NARA-500")
        assertThat(captured.value.errorMessage).isEqualTo("일시 장애")
        assertThat(result.requestKey).isEqualTo(command.requestKey)
        assertThat(result.consecutiveFailureCount).isEqualTo(2)
        assertThat(result.technicalRetryAt).isEqualTo(RETRY_AT)
        verify(runTargetPort).linkExternalFailureEvent(AUTOMATIC_REQUEST_KEY, FAILURE_EVENT_ID, LINKED_AT)
    }

    @DisplayName("같은 자동 외부 실패 재전송은 기존 event 연결을 검증하고 다시 연결하지 않는다")
    @Test
    fun report_duplicateAutomaticFailure_returnsIdempotentOutcome() {
        `when`(acceptancePort.lockForPayloadIngestion(COLLECTION_RUN_ID, NaraCollectionRunOperation.BASE_AMOUNT))
            .thenReturn(NaraCollectionRunOperationStatus.COMPLETED)
        `when`(runTargetPort.findTargetForUpdate(AUTOMATIC_REQUEST_KEY))
            .thenReturn(outcomeTarget().copy(externalFailureEventId = FAILURE_EVENT_ID))
        `when`(technicalFailureService.recordFailure(anyTechnicalCommand()))
            .thenReturn(technicalResult(AUTOMATIC_REQUEST_KEY).copy(duplicate = true))

        val result = service.report(automaticCommand())

        assertThat(result.duplicate).isTrue()
        verify(runTargetPort, never()).linkExternalFailureEvent(AUTOMATIC_REQUEST_KEY, FAILURE_EVENT_ID, LINKED_AT)
    }

    @DisplayName("자동 snapshot의 공고가 실패 요청 대상과 다르면 충돌로 거부한다")
    @Test
    fun report_automaticSnapshotWithDifferentTarget_rejectsConflict() {
        `when`(runTargetPort.findTargetForUpdate(AUTOMATIC_REQUEST_KEY))
            .thenReturn(outcomeTarget().copy(bidNoticeId = BID_NOTICE_ID + 1))

        assertError(GlobalErrorCode.RESOURCE_CONFLICT) { service.report(automaticCommand()) }

        verify(technicalFailureService, never()).recordFailure(anyTechnicalCommand())
    }

    @DisplayName("자동 snapshot과 외부 실패 보고의 업무 유형이 다르면 C006으로 거부한다")
    @Test
    fun report_automaticSnapshotWithDifferentBusinessType_rejectsConsistencyError() {
        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR) {
            service.report(automaticCommand().copy(businessType = BidType.GOODS))
        }

        verify(technicalFailureService, never()).recordFailure(anyTechnicalCommand())
    }

    @DisplayName("terminal 자동 operation의 결과 없는 snapshot에는 신규 외부 실패를 접수하지 않는다")
    @Test
    fun report_terminalAutomaticOperationWithNewOutcome_rejectsBeforeFailureEvent() {
        `when`(acceptancePort.lockForPayloadIngestion(COLLECTION_RUN_ID, NaraCollectionRunOperation.BASE_AMOUNT))
            .thenReturn(NaraCollectionRunOperationStatus.COMPLETED)

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.report(automaticCommand()) }

        verify(technicalFailureService, never()).recordFailure(anyTechnicalCommand())
    }

    @DisplayName("성공 원문이 연결된 자동 snapshot에는 외부 실패를 연결하지 않는다")
    @Test
    fun report_automaticTargetWithSourcePayload_rejectsConflict() {
        `when`(runTargetPort.findTargetForUpdate(AUTOMATIC_REQUEST_KEY))
            .thenReturn(outcomeTarget().copy(sourcePayloadId = 301L))

        assertError(GlobalErrorCode.RESOURCE_CONFLICT) { service.report(automaticCommand()) }

        verify(technicalFailureService, never()).recordFailure(anyTechnicalCommand())
    }

    @DisplayName("자동 실패의 nextCheckAt 누락, requestKey 불일치, 문맥 부재는 C001이다")
    @Test
    fun report_automaticInvalidContracts_rejectWithC001() {
        assertC001 { service.report(automaticCommand(nextCheckAt = null, requestKey = "invalid")) }
        assertC001 { service.report(automaticCommand(requestKey = "invalid")) }
        `when`(recoveryPort.existsAutomaticFailureContext(COLLECTION_RUN_ID, BID_NOTICE_ID)).thenReturn(false)
        assertC001 { service.report(automaticCommand()) }

        verify(technicalFailureService, never()).recordFailure(anyTechnicalCommand())
    }

    @DisplayName("수동 실패는 현재 처리권을 확인하고 수동 요청과 Run operation을 같은 시각에 실패 처리한다")
    @Test
    fun report_manualValid_failsRequestAndOperation() {
        val command = manualCommand()
        `when`(manualPort.findByIdForUpdate(REQUEST_ID)).thenReturn(manualRecord())
        `when`(acceptancePort.lockForPayloadIngestion(COLLECTION_RUN_ID, NaraCollectionRunOperation.BASE_AMOUNT))
            .thenReturn(NaraCollectionRunOperationStatus.PENDING)
        `when`(manualPort.fail(anyManualFailCommand())).thenReturn(true)
        `when`(operationPublicationCoordinator.failAndProject(anyOperationFailCommand())).thenReturn(operationFailureResult())

        val result = service.report(command)

        val manualCaptor = ArgumentCaptor.forClass(BidNoticeBaseAmountManualCollectionFailCommand::class.java)
        verify(manualPort).fail(manualCaptor.capture() ?: fallbackManualFailCommand())
        assertThat(manualCaptor.value.processingJobId).isNull()
        assertThat(manualCaptor.value.errorCode).isEqualTo("NARA-500")
        assertThat(manualCaptor.value.errorMessage).isEqualTo("일시 장애")
        assertThat(manualCaptor.value.completedAt).isEqualTo(FAILED_AT)
        val operationCaptor = ArgumentCaptor.forClass(NaraCollectionRunOperationFailureSaveCommand::class.java)
        verify(operationPublicationCoordinator).failAndProject(operationCaptor.capture() ?: fallbackOperationFailCommand())
        assertThat(operationCaptor.value.failedAt).isEqualTo(FAILED_AT)
        assertThat(result.duplicate).isFalse()
    }

    @DisplayName("이미 FAILED인 같은 수동 요청은 저장 시각으로 projection을 복구하고 상태를 다시 종료하지 않는다")
    @Test
    fun report_manualAlreadyFailed_replaysPublicationWithoutManualRewrite() {
        val terminalAt = FAILED_AT.minusMinutes(9)
        `when`(manualPort.findByIdForUpdate(REQUEST_ID))
            .thenReturn(manualRecord(status = BidNoticeBaseAmountManualCollectionStatus.FAILED, completedAt = terminalAt))
        `when`(technicalFailureService.recordFailure(anyTechnicalCommand()))
            .thenReturn(technicalResult(MANUAL_REQUEST_KEY).copy(duplicate = true))
        `when`(operationPublicationCoordinator.failAndProject(anyOperationFailCommand()))
            .thenReturn(operationFailureResult().copy(duplicate = true))

        val result = service.report(manualCommand())

        assertThat(result.requestKey).isEqualTo(MANUAL_REQUEST_KEY)
        assertThat(result.duplicate).isTrue()
        val replay = ArgumentCaptor.forClass(NaraCollectionRunOperationFailureSaveCommand::class.java)
        verify(operationPublicationCoordinator).failAndProject(replay.capture() ?: fallbackOperationFailCommand())
        assertThat(replay.value.collectionRunId).isEqualTo(COLLECTION_RUN_ID)
        assertThat(replay.value.operation).isEqualTo(NaraCollectionRunOperation.BASE_AMOUNT)
        assertThat(replay.value.errorCode).isEqualTo("NARA-500")
        assertThat(replay.value.errorMessage).isEqualTo("일시 장애")
        assertThat(replay.value.failedAt).isEqualTo(terminalAt)
        verify(manualPort, never()).fail(anyManualFailCommand())
        verify(acceptancePort, never()).lockForPayloadIngestion(COLLECTION_RUN_ID, NaraCollectionRunOperation.BASE_AMOUNT)
    }

    @DisplayName("수동 ID와 token은 둘 다 필요하고 nextCheckAt은 허용하지 않는다")
    @Test
    fun report_manualPairAndScheduleViolations_rejectWithC001() {
        assertC001 {
            service.report(manualCommand(manualProcessingToken = null))
        }
        assertC001 {
            service.report(manualCommand(manualCollectionRequestId = null))
        }
        assertC001 {
            service.report(manualCommand(nextCheckAt = NEXT_CHECK_AT))
        }
    }

    @DisplayName("수동 요청의 canonical key, 존재 여부, 현재 token, PROCESSING 호출 단계가 아니면 C001이다")
    @Test
    fun report_manualInvalidRequestState_rejectsWithC001() {
        assertC001 { service.report(manualCommand(requestKey = "invalid")) }
        assertC001 { service.report(manualCommand()) }

        `when`(manualPort.findByIdForUpdate(REQUEST_ID)).thenReturn(manualRecord())
        assertC001 { service.report(manualCommand(manualProcessingToken = UUID.randomUUID())) }

        `when`(manualPort.findByIdForUpdate(REQUEST_ID))
            .thenReturn(manualRecord(status = BidNoticeBaseAmountManualCollectionStatus.PENDING))
        assertC001 { service.report(manualCommand()) }

        `when`(manualPort.findByIdForUpdate(REQUEST_ID)).thenReturn(manualRecord(processingJobId = 901L))
        assertC001 { service.report(manualCommand()) }
    }

    @DisplayName("저장된 수동 요청 식별 정보나 Run operation 종료 상태 불일치는 C006이다")
    @Test
    fun report_manualConsistencyViolations_rejectWithC006() {
        `when`(manualPort.findByIdForUpdate(REQUEST_ID))
            .thenReturn(manualRecord(bidNoticeId = BID_NOTICE_ID + 1))
        assertC006 { service.report(manualCommand()) }

        `when`(manualPort.findByIdForUpdate(REQUEST_ID)).thenReturn(manualRecord())
        `when`(acceptancePort.lockForPayloadIngestion(COLLECTION_RUN_ID, NaraCollectionRunOperation.BASE_AMOUNT))
            .thenReturn(NaraCollectionRunOperationStatus.COMPLETED)
        assertC006 { service.report(manualCommand()) }
    }

    private fun automaticCommand(
        nextCheckAt: OffsetDateTime? = NEXT_CHECK_AT,
        requestKey: String =
            BidNoticeBaseAmountAutomaticRequestKey.create(
                COLLECTION_RUN_ID,
                BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                BID_NOTICE_ID,
                NEXT_CHECK_AT,
            ),
    ) = command(
        requestKey = requestKey,
        nextCheckAt = nextCheckAt,
        manualCollectionRequestId = null,
        manualProcessingToken = null,
    )

    private fun manualCommand(
        requestKey: String = MANUAL_REQUEST_KEY,
        nextCheckAt: OffsetDateTime? = null,
        manualCollectionRequestId: Long? = REQUEST_ID,
        manualProcessingToken: UUID? = PROCESSING_TOKEN,
    ) = command(requestKey, nextCheckAt, manualCollectionRequestId, manualProcessingToken)

    private fun command(
        requestKey: String,
        nextCheckAt: OffsetDateTime?,
        manualCollectionRequestId: Long?,
        manualProcessingToken: UUID?,
    ) = BidNoticeBaseAmountCollectionFailureReportCommand(
        requestKey = requestKey,
        collectionRunId = COLLECTION_RUN_ID,
        bidNoticeId = BID_NOTICE_ID,
        targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
        businessType = BidType.CONSTRUCTION,
        nextCheckAt = nextCheckAt,
        manualCollectionRequestId = manualCollectionRequestId,
        manualProcessingToken = manualProcessingToken,
        errorCode = " NARA-500 ",
        errorMessage = " 일시 장애 ",
    )

    private fun manualRecord(
        bidNoticeId: Long = BID_NOTICE_ID,
        status: BidNoticeBaseAmountManualCollectionStatus = BidNoticeBaseAmountManualCollectionStatus.PROCESSING,
        processingJobId: Long? = null,
        completedAt: OffsetDateTime? = if (status == BidNoticeBaseAmountManualCollectionStatus.FAILED) FAILED_AT else null,
    ) = BidNoticeBaseAmountManualCollectionRecord(
        requestId = REQUEST_ID,
        manualExecutionId = UUID.fromString("f2f6bc1a-d113-4163-9210-8071c2e41062"),
        idempotencyKey = "manual-idempotency",
        bidNoticeId = bidNoticeId,
        bidNtceNo = "R26BK001",
        bidNtceOrd = "000",
        targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
        businessType = BidType.CONSTRUCTION,
        status = status,
        collectionRunId = COLLECTION_RUN_ID,
        requestKey = MANUAL_REQUEST_KEY,
        processingJobId = processingJobId,
        processingToken = PROCESSING_TOKEN,
        processingStartedAt = FAILED_AT.minusMinutes(1),
        createdAt = FAILED_AT.minusMinutes(2),
        requestedByPrincipal = "test-operator",
        requestedByOperatorId = null,
        completedAt = completedAt,
    )

    private fun technicalResult(requestKey: String) =
        BidNoticeBaseAmountTechnicalFailureResult(
            failureEventId = FAILURE_EVENT_ID,
            requestKey = requestKey,
            duplicate = false,
            technicalStatus = BidNoticeBaseAmountTechnicalStatus.ACTIVE,
            consecutiveFailureCount = 2,
            technicalRetryAt = RETRY_AT,
            needsReviewAt = null,
        )

    private fun outcomeTarget() =
        BidNoticeBaseAmountCollectionRunOutcomeTargetRecord(
            id = 91L,
            collectionRunId = COLLECTION_RUN_ID,
            bidNoticeId = BID_NOTICE_ID,
            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            selectedNextCheckAt = NEXT_CHECK_AT,
            requestKey = AUTOMATIC_REQUEST_KEY,
            sourcePayloadId = null,
            externalFailureEventId = null,
        )

    private fun operationFailureResult() =
        NaraCollectionRunOperationFailureSaveResult(
            collectionRunId = COLLECTION_RUN_ID,
            runStatus = NaraCollectionRunStatus.FAILED,
            operation = NaraCollectionRunOperation.BASE_AMOUNT,
            operationStatus = NaraCollectionRunOperationStatus.FAILED,
            skippedOperations = emptyList(),
            abortedOperations = emptyList(),
            duplicate = false,
        )

    private fun anyTechnicalCommand(): BidNoticeBaseAmountTechnicalFailureCommand =
        any(BidNoticeBaseAmountTechnicalFailureCommand::class.java)
            ?: fallbackTechnicalCommand()

    private fun anyManualFailCommand(): BidNoticeBaseAmountManualCollectionFailCommand =
        any(BidNoticeBaseAmountManualCollectionFailCommand::class.java)
            ?: fallbackManualFailCommand()

    private fun anyOperationFailCommand(): NaraCollectionRunOperationFailureSaveCommand =
        any(NaraCollectionRunOperationFailureSaveCommand::class.java)
            ?: fallbackOperationFailCommand()

    private fun fallbackTechnicalCommand() =
        BidNoticeBaseAmountTechnicalFailureCommand(
            requestKey = "fallback",
            collectionRunId = 1,
            bidNoticeId = 1,
            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            failureSource =
                kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource.NARA_CALL,
            processingJobId = null,
            errorCode = "fallback",
            errorMessage = "fallback",
        )

    private fun fallbackManualFailCommand() = BidNoticeBaseAmountManualCollectionFailCommand(1, null, "fallback", "fallback", FAILED_AT)

    private fun fallbackOperationFailCommand() =
        NaraCollectionRunOperationFailureSaveCommand(
            1,
            NaraCollectionRunOperation.BASE_AMOUNT,
            "fallback",
            "fallback",
            FAILED_AT,
        )

    private fun assertC001(block: () -> Unit) = assertError(GlobalErrorCode.INVALID_INPUT_VALUE, block)

    private fun assertC006(block: () -> Unit) = assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR, block)

    private fun assertError(
        expected: GlobalErrorCode,
        block: () -> Unit,
    ) {
        assertThatThrownBy(block)
            .isInstanceOf(MateException::class.java)
            .satisfies(
                Consumer { exception ->
                    assertThat((exception as MateException).errorCode).isEqualTo(expected)
                },
            )
    }

    private companion object {
        private const val COLLECTION_RUN_ID = 501L
        private const val BID_NOTICE_ID = 71L
        private const val REQUEST_ID = 81L
        private const val FAILURE_EVENT_ID = 101L
        private val PROCESSING_TOKEN = UUID.fromString("98daf696-d02c-455f-abd6-d349c58ab393")
        private val NEXT_CHECK_AT = OffsetDateTime.parse("2026-07-29T11:00:00+09:00")
        private val FAILED_AT = OffsetDateTime.parse("2026-07-29T10:00:00+09:00")
        private val LINKED_AT = FAILED_AT.withOffsetSameInstant(ZoneOffset.UTC)
        private val RETRY_AT = FAILED_AT.plusMinutes(30)
        private val MANUAL_REQUEST_KEY =
            BidNoticeBaseAmountManualRequestKey.requestKey(
                COLLECTION_RUN_ID,
                BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                BID_NOTICE_ID,
            )
        private val AUTOMATIC_REQUEST_KEY =
            BidNoticeBaseAmountAutomaticRequestKey.create(
                COLLECTION_RUN_ID,
                BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                BID_NOTICE_ID,
                NEXT_CHECK_AT,
            )
    }
}
