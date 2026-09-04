package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountFailureEventInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResetCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResumeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateUpdateCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionFailureEventResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountTechnicalStateResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountTechnicalStateResumeLockResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountTechnicalFailureService
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureContext
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BidNoticeBaseAmountSourcePayloadJobTerminalFailureHandlerTest {
    private lateinit var sourcePayloadPort: BidNoticeBaseAmountSourcePayloadPort
    private lateinit var manualCollectionPort: BidNoticeBaseAmountManualCollectionPort
    private lateinit var operationPublicationCoordinator: NaraCollectionRunOperationPublicationCoordinator
    private lateinit var technicalFailureService: BidNoticeBaseAmountTechnicalFailureService
    private lateinit var recoveryPort: RecordingRecoveryPort
    private lateinit var handler: BidNoticeBaseAmountSourcePayloadJobTerminalFailureHandler

    @BeforeEach
    fun setUp() {
        sourcePayloadPort = mock(BidNoticeBaseAmountSourcePayloadPort::class.java)
        manualCollectionPort = mock(BidNoticeBaseAmountManualCollectionPort::class.java)
        operationPublicationCoordinator = mock(NaraCollectionRunOperationPublicationCoordinator::class.java)
        recoveryPort = RecordingRecoveryPort()
        technicalFailureService =
            BidNoticeBaseAmountTechnicalFailureService(
                recoveryPort,
                Clock.fixed(Instant.parse("2026-07-29T06:00:00Z"), ZoneOffset.UTC),
            )
        handler =
            BidNoticeBaseAmountSourcePayloadJobTerminalFailureHandler(
                sourcePayloadPort = sourcePayloadPort,
                manualCollectionPort = manualCollectionPort,
                operationPublicationCoordinator = operationPublicationCoordinator,
                technicalFailureService = technicalFailureService,
                auditRecorder = mock(AdminAuditEventRecorder::class.java),
            )
    }

    @DisplayName("WINDOW 원문 Job 실패는 특정 공고의 기술 실패로 환산하지 않는다")
    @Test
    fun handle_windowPayload_skipsTargetFailure() {
        `when`(sourcePayloadPort.findByProcessingJobId(JOB_ID)).thenReturn(payload(requestScope = BidNoticeBaseAmountRequestScope.WINDOW))

        handler.handle(context())

        assertThat(recoveryPort.events).isEmpty()
        verifyNoInteractions(manualCollectionPort, operationPublicationCoordinator)
    }

    @DisplayName("A_VALUE 단건 Job 실패는 해당 공고와 대상의 기술 실패로 정확히 변환한다")
    @Test
    fun handle_aValueBidNoticePayload_recordsTargetFailure() {
        `when`(sourcePayloadPort.findByProcessingJobId(JOB_ID))
            .thenReturn(payload(sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE))

        handler.handle(context())

        assertThat(recoveryPort.events.single())
            .extracting(
                BidNoticeBaseAmountFailureEventInsertCommand::requestKey,
                BidNoticeBaseAmountFailureEventInsertCommand::collectionRunId,
                BidNoticeBaseAmountFailureEventInsertCommand::bidNoticeId,
                BidNoticeBaseAmountFailureEventInsertCommand::targetType,
                BidNoticeBaseAmountFailureEventInsertCommand::failureSource,
                BidNoticeBaseAmountFailureEventInsertCommand::processingJobId,
            ).containsExactly(
                REQUEST_KEY,
                COLLECTION_RUN_ID,
                BID_NOTICE_ID,
                BidNoticeBaseAmountCollectionTargetType.A_VALUE,
                BidNoticeBaseAmountCollectionFailureSource.SOURCE_PAYLOAD_JOB,
                JOB_ID,
            )
        verifyNoInteractions(manualCollectionPort, operationPublicationCoordinator)
    }

    @DisplayName("수동 단건 Job 실패는 기술 상태, 수동 요청과 Collection Run을 같은 handler에서 실패 처리한다")
    @Test
    fun handle_manualPayload_failsEveryRelatedState() {
        val manual = manualRecord()
        `when`(sourcePayloadPort.findByProcessingJobId(JOB_ID))
            .thenReturn(payload(manualCollectionRequestId = manual.requestId))
        `when`(manualCollectionPort.findByProcessingJobIdForUpdate(JOB_ID)).thenReturn(manual)
        val expectedManualFailure =
            BidNoticeBaseAmountManualCollectionFailCommand(
                requestId = manual.requestId,
                processingJobId = JOB_ID,
                errorCode = ERROR_CODE,
                errorMessage = ERROR_MESSAGE,
                completedAt = FAILED_AT,
            )
        `when`(manualCollectionPort.fail(expectedManualFailure)).thenReturn(true)

        handler.handle(context())

        verify(manualCollectionPort).fail(expectedManualFailure)
        verify(operationPublicationCoordinator)
            .failAndProject(
                NaraCollectionRunOperationFailureSaveCommand(
                    collectionRunId = COLLECTION_RUN_ID,
                    operation = NaraCollectionRunOperation.BASE_AMOUNT,
                    errorCode = ERROR_CODE,
                    errorMessage = ERROR_MESSAGE,
                    failedAt = FAILED_AT,
                ),
            )
        assertThat(recoveryPort.events).hasSize(1)
    }

    @DisplayName("Job과 연결된 원문이 없으면 다른 상태를 변경하기 전에 영구 실패한다")
    @Test
    fun handle_missingPayload_throwsBeforeAnyWrite() {
        `when`(sourcePayloadPort.findByProcessingJobId(JOB_ID)).thenReturn(null)

        assertThatThrownBy { handler.handle(context()) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        assertThat(recoveryPort.events).isEmpty()
        verifyNoInteractions(manualCollectionPort, operationPublicationCoordinator)
    }

    @DisplayName("원문의 Job, requestKey, Run 또는 operation 연결이 다르면 영구 실패한다")
    @Test
    fun handle_payloadIdentityMismatch_rejectsEveryMismatch() {
        val mismatches =
            listOf(
                payload().copy(processingJobId = JOB_ID + 1),
                payload().copy(requestKey = "different-key"),
                payload().copy(collectionRunId = COLLECTION_RUN_ID + 1),
                payload().copy(collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST),
            )

        mismatches.forEach { mismatch ->
            `when`(sourcePayloadPort.findByProcessingJobId(JOB_ID)).thenReturn(mismatch)

            assertThatThrownBy { handler.handle(context()) }
                .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
        }
        assertThat(recoveryPort.events).isEmpty()
        verifyNoInteractions(manualCollectionPort, operationPublicationCoordinator)
    }

    @DisplayName("단건 Job에 Run ID가 없으면 기술 실패를 기록하지 않고 영구 실패한다")
    @Test
    fun handle_bidNoticeWithoutCollectionRun_rejectsBeforeWrite() {
        `when`(sourcePayloadPort.findByProcessingJobId(JOB_ID)).thenReturn(payload())

        assertThatThrownBy { handler.handle(context(collectionRunId = null)) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        assertThat(recoveryPort.events).isEmpty()
    }

    @DisplayName("수동 요청과 원문의 요청 ID 또는 Run 연결이 다르면 어떤 상태도 실패 처리하지 않는다")
    @Test
    fun handle_manualRelationshipMismatch_rejectsBeforeWrite() {
        `when`(sourcePayloadPort.findByProcessingJobId(JOB_ID))
            .thenReturn(payload(manualCollectionRequestId = MANUAL_REQUEST_ID))
        `when`(manualCollectionPort.findByProcessingJobIdForUpdate(JOB_ID))
            .thenReturn(manualRecord().copy(requestId = MANUAL_REQUEST_ID + 1))

        assertThatThrownBy { handler.handle(context()) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        assertThat(recoveryPort.events).isEmpty()
        verifyNoInteractions(operationPublicationCoordinator)
        verify(manualCollectionPort).findByProcessingJobIdForUpdate(JOB_ID)
        verifyNoMoreInteractions(manualCollectionPort)
    }

    private fun context(collectionRunId: Long? = COLLECTION_RUN_ID) =
        NaraSourcePayloadJobTerminalFailureContext(
            jobId = JOB_ID,
            payloadType = NaraSourcePayloadType.BASE_AMOUNT,
            requestKey = REQUEST_KEY,
            collectionRunId = collectionRunId,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            errorCode = ERROR_CODE,
            errorMessage = ERROR_MESSAGE,
            failedAt = FAILED_AT,
        )

    private fun payload(
        requestScope: BidNoticeBaseAmountRequestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
        sourceOperation: BidNoticeBaseAmountSourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
        manualCollectionRequestId: Long? = null,
    ) = BidNoticeBaseAmountSourcePayloadResult(
        id = 31L,
        processingJobId = JOB_ID,
        collectionRunId = COLLECTION_RUN_ID,
        collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
        sourceOperation = sourceOperation,
        businessType = BidType.CONSTRUCTION,
        requestScope = requestScope,
        requestKey = REQUEST_KEY,
        requestParams = JSON_MAPPER.readTree("{}"),
        targetBidNoticeId = if (requestScope == BidNoticeBaseAmountRequestScope.BID_NOTICE) BID_NOTICE_ID else null,
        requestedBidNtceNo = if (requestScope == BidNoticeBaseAmountRequestScope.BID_NOTICE) "R26BK000001" else null,
        requestedBidNtceOrd = if (requestScope == BidNoticeBaseAmountRequestScope.BID_NOTICE) "000" else null,
        manualCollectionRequestId = manualCollectionRequestId,
        itemCount = 0,
        payloadJson = JSON_MAPPER.readTree("{}"),
        fetchedAt = FAILED_AT.minusMinutes(1),
    )

    private fun manualRecord() =
        BidNoticeBaseAmountManualCollectionRecord(
            requestId = MANUAL_REQUEST_ID,
            manualExecutionId = UUID.fromString("db525292-4d06-4748-b741-cbbdd5898c37"),
            idempotencyKey = "operator-request-1",
            bidNoticeId = BID_NOTICE_ID,
            bidNtceNo = "R26BK000001",
            bidNtceOrd = "000",
            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            status = BidNoticeBaseAmountManualCollectionStatus.PROCESSING,
            collectionRunId = COLLECTION_RUN_ID,
            requestKey = REQUEST_KEY,
            processingJobId = JOB_ID,
            processingToken = UUID.fromString("29138ebd-e335-4288-b95a-12ea03123645"),
            processingStartedAt = FAILED_AT.minusMinutes(10),
            createdAt = FAILED_AT.minusMinutes(20),
            requestedByPrincipal = "test-operator",
            requestedByOperatorId = null,
            completedAt = null,
        )

    private class RecordingRecoveryPort : BidNoticeBaseAmountCollectionRecoveryPort {
        val events = mutableListOf<BidNoticeBaseAmountFailureEventInsertCommand>()

        override fun existsAutomaticFailureContext(
            collectionRunId: Long,
            bidNoticeId: Long,
        ): Boolean = true

        override fun insertFailureEventIfAbsent(
            command: BidNoticeBaseAmountFailureEventInsertCommand,
        ): BidNoticeBaseAmountCollectionFailureEventResult {
            events += command
            return BidNoticeBaseAmountCollectionFailureEventResult(
                id = events.size.toLong(),
                requestKey = command.requestKey,
                collectionRunId = command.collectionRunId,
                bidNoticeId = command.bidNoticeId,
                targetType = command.targetType,
                failureSource = command.failureSource,
                processingJobId = command.processingJobId,
                duplicate = false,
            )
        }

        override fun lockOrCreateTechnicalState(
            bidNoticeId: Long,
            targetType: BidNoticeBaseAmountCollectionTargetType,
            createdAt: OffsetDateTime,
        ) = BidNoticeBaseAmountTechnicalStateResult(
            technicalStatus = BidNoticeBaseAmountTechnicalStatus.ACTIVE,
            consecutiveFailureCount = 0,
            technicalRetryAt = null,
            needsReviewAt = null,
        )

        override fun findTechnicalState(
            bidNoticeId: Long,
            targetType: BidNoticeBaseAmountCollectionTargetType,
        ): BidNoticeBaseAmountTechnicalStateResult? = null

        override fun updateTechnicalState(command: BidNoticeBaseAmountTechnicalStateUpdateCommand) = Unit

        override fun resetTechnicalState(command: BidNoticeBaseAmountTechnicalStateResetCommand) = Unit

        override fun findResumeTargetForUpdate(
            bidNoticeId: Long,
            targetType: BidNoticeBaseAmountCollectionTargetType,
        ): BidNoticeBaseAmountTechnicalStateResumeLockResult? = null

        override fun resumeTechnicalState(command: BidNoticeBaseAmountTechnicalStateResumeCommand) = Unit
    }

    private companion object {
        private val JSON_MAPPER = JsonMapper.builder().build()
        private const val JOB_ID = 11L
        private const val COLLECTION_RUN_ID = 21L
        private const val BID_NOTICE_ID = 71L
        private const val MANUAL_REQUEST_ID = 91L
        private const val REQUEST_KEY = "BASE_AMOUNT_MANUAL:21:BASE_AMOUNT:71"
        private const val ERROR_CODE = "PERMANENT_PROCESSING_FAILURE"
        private const val ERROR_MESSAGE = "원문 처리에 실패했습니다."
        private val FAILED_AT = OffsetDateTime.parse("2026-07-29T06:00:00Z")
    }
}
