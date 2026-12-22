package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunOutcomeTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeAValueComponentDefinitionResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkRetryWaitCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobRecoveryCandidateQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobExhaustedCandidateResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.baseamount.event.BidNoticeBaseAmountSourcePayloadReceivedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.event.MateEventType
import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraSourcePayloadErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.context.ApplicationEventPublisher
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobExhaustedFailureCommand as ExhaustedFailureCommand

class BidNoticeBaseAmountSourcePayloadIngestionServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val clock = Clock.fixed(Instant.parse("2026-07-25T01:30:00Z"), ZoneId.of("Asia/Seoul"))
    private lateinit var sourcePayloadPort: FakeSourcePayloadPort
    private lateinit var manualCollectionPort: BidNoticeBaseAmountManualCollectionPort
    private lateinit var runTargetPort: BidNoticeBaseAmountCollectionRunTargetPort
    private lateinit var processingJobPort: FakeProcessingJobPort
    private lateinit var eventPublisher: RecordingEventPublisher
    private var operationStatus = NaraCollectionRunOperationStatus.PENDING
    private lateinit var service: BidNoticeBaseAmountSourcePayloadIngestionService

    @BeforeEach
    fun setUp() {
        sourcePayloadPort = FakeSourcePayloadPort()
        manualCollectionPort = mock(BidNoticeBaseAmountManualCollectionPort::class.java)
        runTargetPort = mock(BidNoticeBaseAmountCollectionRunTargetPort::class.java)
        processingJobPort = FakeProcessingJobPort()
        eventPublisher = RecordingEventPublisher()
        service =
            BidNoticeBaseAmountSourcePayloadIngestionService(
                sourcePayloadPort = sourcePayloadPort,
                manualCollectionPort = manualCollectionPort,
                runTargetPort = runTargetPort,
                processingJobPort = processingJobPort,
                operationAcceptancePort = NaraCollectionRunOperationAcceptancePort { _, _ -> operationStatus },
                businessTypePolicy = BidNoticeBaseAmountBusinessTypePolicy(),
                eventPublisher = eventPublisher,
                clock = clock,
                fence =
                    kr.co.mate.mate_api.application.service.bid.collectionrange
                        .ingestionOnlyFence(),
            )
    }

    @DisplayName("신규 WINDOW 원문은 Job과 저장 command의 item 수를 같게 만들고 이벤트를 한 번 발행한다")
    @Test
    fun ingest_newWindowRequest_savesConsistentJobAndPayloadAndPublishesOneEvent() {
        val command = windowCommand(payloadJson = payloadWithItems("""[{"bidNtceNo":"A"},{"bidNtceNo":"B"}]"""))

        val result = service.ingest(command)

        assertThat(processingJobPort.insertedCommand)
            .extracting(
                NaraSourcePayloadJobInsertCommand::payloadType,
                NaraSourcePayloadJobInsertCommand::collectionRunId,
                NaraSourcePayloadJobInsertCommand::collectionOperation,
                NaraSourcePayloadJobInsertCommand::pageNo,
                NaraSourcePayloadJobInsertCommand::itemCount,
            ).containsExactly(
                NaraSourcePayloadType.BASE_AMOUNT,
                COLLECTION_RUN_ID,
                NaraCollectionRunOperation.BASE_AMOUNT,
                1,
                2,
            )
        assertThat(sourcePayloadPort.insertedCommand)
            .extracting(
                BidNoticeBaseAmountSourcePayloadInsertCommand::processingJobId,
                BidNoticeBaseAmountSourcePayloadInsertCommand::itemCount,
                BidNoticeBaseAmountSourcePayloadInsertCommand::savedAt,
            ).containsExactly(JOB_ID, 2, OffsetDateTime.parse("2026-07-25T10:30:00+09:00"))
        assertThat(result.receivedItemCount).isEqualTo(2)
        assertThat(result.duplicate).isFalse()
        val event = eventPublisher.events.single() as MateEvent<*>
        assertThat(event.eventType).isEqualTo(MateEventType.BASE_AMOUNT_SOURCE_PAYLOAD_RECEIVED)
        assertThat(event.payload).isEqualTo(BidNoticeBaseAmountSourcePayloadReceivedPayload(JOB_ID))
    }

    @DisplayName("신규 자동 BID_NOTICE 원문은 잠근 snapshot에 source payload를 연결한다")
    @Test
    fun ingest_newAutomaticBidNotice_linksSourcePayloadToSnapshot() {
        val command = automaticCommand()
        `when`(runTargetPort.findTargetForUpdate(AUTOMATIC_REQUEST_KEY)).thenReturn(outcomeTarget())
        `when`(runTargetPort.linkSourcePayload(AUTOMATIC_REQUEST_KEY, SOURCE_PAYLOAD_ID, SAVED_AT)).thenReturn(true)

        val result = service.ingest(command)

        assertThat(result.duplicate).isFalse()
        verify(runTargetPort).linkSourcePayload(AUTOMATIC_REQUEST_KEY, SOURCE_PAYLOAD_ID, SAVED_AT)
        assertThat(eventPublisher.events).hasSize(1)
    }

    @DisplayName("같은 자동 원문 재전송은 기존 snapshot 연결을 검증하고 건수를 늘리지 않는다")
    @Test
    fun ingest_duplicateAutomaticBidNotice_returnsExistingOutcome() {
        val command = automaticCommand()
        operationStatus = NaraCollectionRunOperationStatus.COMPLETED
        `when`(runTargetPort.findTargetForUpdate(AUTOMATIC_REQUEST_KEY))
            .thenReturn(outcomeTarget(sourcePayloadId = SOURCE_PAYLOAD_ID))
        processingJobPort.existingJob =
            jobResult(duplicate = true).copy(
                requestKey = AUTOMATIC_REQUEST_KEY,
                pageNo = null,
            )
        sourcePayloadPort.foundResult =
            savedResult().copy(
                requestKey = AUTOMATIC_REQUEST_KEY,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                targetBidNoticeId = BID_NOTICE_ID,
                requestedBidNtceNo = "2026070001",
                requestedBidNtceOrd = "00",
            )

        val result = service.ingest(command)

        assertThat(result.duplicate).isTrue()
        verify(runTargetPort, never()).linkSourcePayload(AUTOMATIC_REQUEST_KEY, SOURCE_PAYLOAD_ID, SAVED_AT)
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("자동 snapshot의 공고가 요청 대상과 다르면 성공 원문을 충돌로 거부한다")
    @Test
    fun ingest_automaticSnapshotWithDifferentTarget_rejectsConflict() {
        `when`(runTargetPort.findTargetForUpdate(AUTOMATIC_REQUEST_KEY))
            .thenReturn(outcomeTarget().copy(bidNoticeId = BID_NOTICE_ID + 1))

        assertError(GlobalErrorCode.RESOURCE_CONFLICT) { service.ingest(automaticCommand()) }

        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
    }

    @DisplayName("자동 snapshot과 원문 접수의 업무 유형이 다르면 C006으로 거부한다")
    @Test
    fun ingest_automaticSnapshotWithDifferentBusinessType_rejectsConsistencyError() {
        `when`(runTargetPort.findTargetForUpdate(AUTOMATIC_REQUEST_KEY)).thenReturn(outcomeTarget())

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR) {
            service.ingest(automaticCommand().copy(businessType = BidType.GOODS))
        }

        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    @DisplayName("물품과 용역 A_VALUE 원문 접수는 저장 전에 거부한다")
    fun ingest_nonConstructionAValue_rejectsBeforeWrite(businessType: BidType) {
        val command =
            automaticCommand().copy(
                sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE,
                businessType = businessType,
            )

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.ingest(command) }

        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
    }

    @DisplayName("terminal 자동 operation의 결과 없는 snapshot에는 신규 성공 원문을 접수하지 않는다")
    @Test
    fun ingest_terminalAutomaticOperationWithNewOutcome_rejectsBeforeInsert() {
        operationStatus = NaraCollectionRunOperationStatus.COMPLETED
        `when`(runTargetPort.findTargetForUpdate(AUTOMATIC_REQUEST_KEY)).thenReturn(outcomeTarget())

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.ingest(automaticCommand()) }

        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
    }

    @DisplayName("외부 실패가 연결된 자동 snapshot에는 성공 원문을 연결하지 않는다")
    @Test
    fun ingest_automaticTargetWithExternalFailure_rejectsConflict() {
        `when`(runTargetPort.findTargetForUpdate(AUTOMATIC_REQUEST_KEY))
            .thenReturn(outcomeTarget(externalFailureEventId = 801L))

        assertError(GlobalErrorCode.RESOURCE_CONFLICT) { service.ingest(automaticCommand()) }

        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
    }

    @DisplayName("같은 논리 요청은 fetchedAt과 원문 내용이 달라도 terminal 작업에서 기존 결과를 반환한다")
    @ParameterizedTest
    @EnumSource(
        value = NaraCollectionRunOperationStatus::class,
        names = ["COMPLETED", "PARTIALLY_FAILED", "FAILED", "SKIPPED", "ABORTED"],
    )
    fun ingest_terminalOperationWithLogicalDuplicate_returnsExistingResult(terminalStatus: NaraCollectionRunOperationStatus) {
        operationStatus = terminalStatus
        processingJobPort.existingJob =
            jobResult(
                duplicate = true,
                status = NaraSourcePayloadJobStatus.PROCESSING,
            )
        sourcePayloadPort.foundResult =
            savedResult(
                fetchedAt = OffsetDateTime.parse("2026-07-24T09:00:00+09:00"),
                payloadJson = jsonMapper.readTree("""{"old":true}"""),
            )

        val result =
            service.ingest(
                windowCommand(
                    fetchedAt = OffsetDateTime.parse("2026-07-25T20:00:00+09:00"),
                    payloadJson = jsonMapper.readTree("""{"new":true}"""),
                ),
            )

        assertThat(result.duplicate).isTrue()
        assertThat(result.status).isEqualTo(NaraSourcePayloadJobStatus.RECEIVED)
        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("terminal 작업의 신규 requestKey는 Job과 원문을 만들지 않고 거부한다")
    @ParameterizedTest
    @EnumSource(
        value = NaraCollectionRunOperationStatus::class,
        names = ["COMPLETED", "PARTIALLY_FAILED", "FAILED", "SKIPPED", "ABORTED"],
    )
    fun ingest_terminalOperationWithNewRequest_rejectsBeforeInsert(terminalStatus: NaraCollectionRunOperationStatus) {
        operationStatus = terminalStatus

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            service.ingest(windowCommand())
        }

        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("삭제된 기존 Job의 requestKey는 terminal 여부와 관계없이 재사용할 수 없다")
    @Test
    fun ingest_deletedExistingJob_rejectsRequestKeyReuse() {
        operationStatus = NaraCollectionRunOperationStatus.COMPLETED
        processingJobPort.existingJob =
            jobResult(
                duplicate = true,
                deletedAt = OffsetDateTime.parse("2026-07-25T09:00:00+09:00"),
            )

        assertError(NaraSourcePayloadErrorCode.DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED) {
            service.ingest(windowCommand())
        }

        assertThat(sourcePayloadPort.findCalls).isZero()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("저장된 요청 파라미터와 숫자 표기만 다른 재전송은 같은 요청으로 보고 기존 결과를 반환한다")
    @Test
    fun ingest_duplicateWithEquivalentNumericRequestParams_returnsExistingResult() {
        operationStatus = NaraCollectionRunOperationStatus.COMPLETED
        processingJobPort.existingJob = jobResult(duplicate = true, status = NaraSourcePayloadJobStatus.PROCESSING)
        sourcePayloadPort.foundResult = savedResult().copy(requestParams = jsonMapper.readTree("""{"pageNo":1,"numOfRows":100}"""))
        val decimalMapper = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build()

        val result =
            service.ingest(
                windowCommand().copy(requestParams = decimalMapper.readTree("""{"pageNo":1.0,"numOfRows":1E2}""")),
            )

        assertThat(result.duplicate).isTrue()
    }

    @DisplayName("숫자가 아닌 요청 파라미터는 값이 같을 때만 같은 요청으로 보고, 다르면 거부한다")
    @Test
    fun ingest_duplicateWithTextRequestParam_comparesExactValue() {
        operationStatus = NaraCollectionRunOperationStatus.COMPLETED
        processingJobPort.existingJob = jobResult(duplicate = true, status = NaraSourcePayloadJobStatus.PROCESSING)
        sourcePayloadPort.foundResult =
            savedResult().copy(requestParams = jsonMapper.readTree("""{"pageNo":1,"inqryBgnDt":"202607250000"}"""))

        val sameText = windowCommand().copy(requestParams = jsonMapper.readTree("""{"pageNo":1.0,"inqryBgnDt":"202607250000"}"""))
        val otherText = windowCommand().copy(requestParams = jsonMapper.readTree("""{"pageNo":1.0,"inqryBgnDt":"202607260000"}"""))

        assertThat(service.ingest(sameText).duplicate).isTrue()
        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR) { service.ingest(otherText) }
    }

    @DisplayName("기존 Job과 연결된 원문이 없으면 비대칭 중복을 내부 오류로 거부한다")
    @Test
    fun ingest_existingJobWithoutPayload_rejectsBrokenInvariant() {
        processingJobPort.existingJob = jobResult(duplicate = true)
        sourcePayloadPort.foundResult = null

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR) {
            service.ingest(windowCommand())
        }

        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("같은 requestKey의 논리 식별 필드 하나라도 다르면 중복 성공으로 숨기지 않는다")
    @Test
    fun ingest_reusedRequestKeyWithLogicalMismatch_rejectsEveryIdentityDifference() {
        processingJobPort.existingJob = jobResult(duplicate = true)
        val base = savedResult()
        val mismatches =
            listOf(
                "sourceOperation" to base.copy(sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE),
                "requestScope" to base.copy(requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE),
                "targetBidNoticeId" to base.copy(targetBidNoticeId = 99L),
                "requestedBidNtceNo" to base.copy(requestedBidNtceNo = "OTHER"),
                "requestedBidNtceOrd" to base.copy(requestedBidNtceOrd = "01"),
                "requestParams" to base.copy(requestParams = jsonMapper.readTree("""{"pageNo":2}""")),
                "itemCount" to base.copy(itemCount = 1),
                "processingJobId" to base.copy(processingJobId = JOB_ID + 1),
            )

        mismatches.forEach { (field, mismatchedResult) ->
            sourcePayloadPort.foundResult = mismatchedResult
            assertThatThrownBy { service.ingest(windowCommand()) }
                .describedAs(field)
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                }
        }
    }

    @DisplayName("기존 Job의 실행, 작업, 페이지 또는 payload 유형이 다르면 내부 오류로 거부한다")
    @Test
    fun ingest_reusedRequestKeyWithJobIdentityMismatch_rejects() {
        val base = jobResult(duplicate = true)
        val mismatches =
            listOf(
                "payloadType" to base.copy(payloadType = NaraSourcePayloadType.BID_NOTICE_LIST),
                "collectionRunId" to base.copy(collectionRunId = COLLECTION_RUN_ID + 1),
                "collectionOperation" to base.copy(collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT),
                "pageNo" to base.copy(pageNo = 2),
            )

        mismatches.forEach { (field, mismatchedJob) ->
            processingJobPort.existingJob = mismatchedJob
            assertThatThrownBy { service.ingest(windowCommand()) }
                .describedAs(field)
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                }
        }
    }

    @DisplayName("WINDOW 요청은 BASE_AMOUNT, 양수 pageNo, target 식별값 없음 계약을 모두 지켜야 한다")
    @Test
    fun ingest_invalidWindowScope_rejectsEveryInvalidCombination() {
        val base = windowCommand()
        val invalidCommands =
            listOf(
                base.copy(sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE),
                base.copy(pageNo = null),
                base.copy(pageNo = 0),
                base.copy(pageNo = -1),
                base.copy(targetBidNoticeId = 1L),
                base.copy(requestedBidNtceNo = "2026070001"),
                base.copy(requestedBidNtceOrd = "00"),
            )

        invalidCommands.forEach { command ->
            assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
                service.ingest(command)
            }
        }

        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
    }

    @DisplayName("BID_NOTICE 요청은 target 세 값이 모두 필요하고 pageNo를 허용하지 않는다")
    @Test
    fun ingest_invalidBidNoticeScope_rejectsEveryInvalidCombination() {
        val base = bidNoticeCommand()
        val invalidCommands =
            listOf(
                base.copy(targetBidNoticeId = null),
                base.copy(requestedBidNtceNo = null),
                base.copy(requestedBidNtceNo = " "),
                base.copy(requestedBidNtceOrd = null),
                base.copy(requestedBidNtceOrd = " "),
                base.copy(pageNo = 1),
            )

        invalidCommands.forEach { command ->
            assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
                service.ingest(command)
            }
        }

        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
    }

    @DisplayName("중복 Job의 처리 상태는 접수 응답 상태 계약대로 변환한다")
    @Test
    fun ingest_duplicateJob_mapsEveryProcessingStatusToResponseContract() {
        NaraSourcePayloadJobStatus.entries.forEach { status ->
            processingJobPort.existingJob = jobResult(duplicate = true, status = status)
            sourcePayloadPort.foundResult = savedResult()

            val result = service.ingest(windowCommand())

            val expected =
                when (status) {
                    NaraSourcePayloadJobStatus.PROCESSING,
                    NaraSourcePayloadJobStatus.RETRY_WAIT,
                    -> NaraSourcePayloadJobStatus.RECEIVED

                    else -> status
                }
            assertThat(result.status).describedAs(status.name).isEqualTo(expected)
        }
    }

    @DisplayName("수동 요청 ID와 processing token은 반드시 함께 전달해야 한다")
    @Test
    fun ingest_manualIdentityPartiallyMissing_rejectsBeforeAnyWrite() {
        val base = manualCommand()
        val invalidCommands =
            listOf(
                base.copy(manualCollectionRequestId = null),
                base.copy(manualProcessingToken = null),
            )

        invalidCommands.forEach { invalid ->
            assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
                service.ingest(invalid)
            }
        }
        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("현재 PROCESSING token이 아닌 수동 요청은 C007로 새 원문 접수를 거부한다")
    @Test
    fun ingest_manualRequestWithoutCurrentProcessingRight_rejectsBeforeJobInsert() {
        val command = manualCommand()
        val invalidRecords =
            listOf(
                manualRecord().copy(status = BidNoticeBaseAmountManualCollectionStatus.PENDING),
                manualRecord().copy(processingToken = UUID.randomUUID()),
            )

        invalidRecords.forEach { invalidRecord ->
            `when`(manualCollectionPort.findByIdForUpdate(MANUAL_REQUEST_ID)).thenReturn(invalidRecord)

            assertError(GlobalErrorCode.RESOURCE_CONFLICT) {
                service.ingest(command)
            }
        }
        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("기존 Job이 조회되지 않는데 수동 요청에 Job이 연결돼 있으면 C006으로 거부한다")
    @Test
    fun ingest_manualRequestWithDanglingJobLink_rejectsBrokenInvariant() {
        `when`(manualCollectionPort.findByIdForUpdate(MANUAL_REQUEST_ID))
            .thenReturn(manualRecord().copy(processingJobId = JOB_ID))

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR) {
            service.ingest(manualCommand())
        }

        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("중복 Job 접수도 현재 PROCESSING token이 아니면 C007로 거부한다")
    @Test
    fun ingest_manualDuplicateWithoutCurrentProcessingRight_rejectsBeforeExistingResult() {
        val command = manualCommand()
        processingJobPort.existingJobForUpdate =
            jobResult(duplicate = true).copy(
                requestKey = command.requestKey,
                pageNo = null,
            )
        val invalidRecords =
            listOf(
                manualRecord().copy(
                    status = BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED,
                    processingJobId = JOB_ID,
                    processingToken = null,
                ),
                manualRecord().copy(
                    processingJobId = JOB_ID,
                    processingToken = UUID.randomUUID(),
                ),
            )

        invalidRecords.forEach { invalidRecord ->
            `when`(manualCollectionPort.findByIdForUpdate(MANUAL_REQUEST_ID)).thenReturn(invalidRecord)

            assertError(GlobalErrorCode.RESOURCE_CONFLICT) {
                service.ingest(command)
            }
        }

        assertThat(sourcePayloadPort.findCalls).isZero()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("중복 Job 접수는 현재 PROCESSING token과 Job 연결이 모두 일치하면 기존 결과를 반환한다")
    @Test
    fun ingest_manualDuplicateWithCurrentProcessingRight_returnsExistingResult() {
        val command = manualCommand()
        processingJobPort.existingJobForUpdate =
            jobResult(duplicate = true).copy(
                requestKey = command.requestKey,
                pageNo = null,
            )
        `when`(manualCollectionPort.findByIdForUpdate(MANUAL_REQUEST_ID))
            .thenReturn(manualRecord().copy(processingJobId = JOB_ID))
        sourcePayloadPort.foundResult =
            savedResult().copy(
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                requestKey = command.requestKey,
                targetBidNoticeId = BID_NOTICE_ID,
                requestedBidNtceNo = "2026070001",
                requestedBidNtceOrd = "00",
                manualCollectionRequestId = MANUAL_REQUEST_ID,
            )

        val result = service.ingest(command)

        assertThat(result.duplicate).isTrue()
        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("수동 요청과 원문 접수의 Run, 공고, 대상 또는 requestKey가 다르면 C006으로 거부한다")
    @Test
    fun ingest_manualStoredIdentityMismatch_rejectsEveryMismatch() {
        val command = manualCommand()
        val mismatches =
            listOf(
                manualRecord().copy(collectionRunId = COLLECTION_RUN_ID + 1),
                manualRecord().copy(bidNoticeId = BID_NOTICE_ID + 1),
                manualRecord().copy(targetType = BidNoticeBaseAmountCollectionTargetType.A_VALUE),
                manualRecord().copy(requestKey = "different-key"),
            )

        mismatches.forEach { mismatch ->
            `when`(manualCollectionPort.findByIdForUpdate(MANUAL_REQUEST_ID)).thenReturn(mismatch)

            assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR) {
                service.ingest(command)
            }
        }
        assertThat(processingJobPort.insertedCommandOrNull).isNull()
        assertThat(sourcePayloadPort.insertedCommandOrNull).isNull()
    }

    @DisplayName("현재 수동 token의 원문은 Job과 원문을 저장하고 수동 요청에 Job을 연결한 뒤 이벤트를 발행한다")
    @Test
    fun ingest_manualCurrentToken_linksJobAndPublishesEvent() {
        val command = manualCommand()
        `when`(manualCollectionPort.findByIdForUpdate(MANUAL_REQUEST_ID)).thenReturn(manualRecord())
        `when`(
            manualCollectionPort.linkProcessingJob(
                requestId = MANUAL_REQUEST_ID,
                processingToken = MANUAL_PROCESSING_TOKEN,
                processingJobId = JOB_ID,
                updatedAt = OffsetDateTime.parse("2026-07-25T10:30:00+09:00"),
            ),
        ).thenReturn(true)

        val result = service.ingest(command)

        assertThat(result.duplicate).isFalse()
        assertThat(sourcePayloadPort.insertedCommand.manualCollectionRequestId).isEqualTo(MANUAL_REQUEST_ID)
        assertThat(sourcePayloadPort.insertedCommand.requestScope).isEqualTo(BidNoticeBaseAmountRequestScope.BID_NOTICE)
        verify(manualCollectionPort)
            .linkProcessingJob(
                requestId = MANUAL_REQUEST_ID,
                processingToken = MANUAL_PROCESSING_TOKEN,
                processingJobId = JOB_ID,
                updatedAt = OffsetDateTime.parse("2026-07-25T10:30:00+09:00"),
            )
        assertThat(eventPublisher.events).hasSize(1)
    }

    private fun windowCommand(
        fetchedAt: OffsetDateTime = OffsetDateTime.parse("2026-07-25T10:20:00+09:00"),
        payloadJson: JsonNode = payloadWithItems("[]"),
    ): BidNoticeBaseAmountSourcePayloadIngestCommand =
        BidNoticeBaseAmountSourcePayloadIngestCommand(
            requestKey = REQUEST_KEY,
            collectionRunId = COLLECTION_RUN_ID,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
            pageNo = 1,
            targetBidNoticeId = null,
            requestedBidNtceNo = null,
            requestedBidNtceOrd = null,
            requestParams = requestParams(),
            fetchedAt = fetchedAt,
            payloadJson = payloadJson,
        )

    private fun bidNoticeCommand(): BidNoticeBaseAmountSourcePayloadIngestCommand =
        windowCommand().copy(
            requestKey = "base-amount:notice:1",
            requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
            pageNo = null,
            targetBidNoticeId = 10L,
            requestedBidNtceNo = "2026070001",
            requestedBidNtceOrd = "00",
        )

    private fun automaticCommand(): BidNoticeBaseAmountSourcePayloadIngestCommand =
        bidNoticeCommand().copy(
            requestKey = AUTOMATIC_REQUEST_KEY,
            targetBidNoticeId = BID_NOTICE_ID,
            nextCheckAt = NEXT_CHECK_AT,
        )

    private fun outcomeTarget(
        sourcePayloadId: Long? = null,
        externalFailureEventId: Long? = null,
    ) = BidNoticeBaseAmountCollectionRunOutcomeTargetRecord(
        id = 800L,
        collectionRunId = COLLECTION_RUN_ID,
        bidNoticeId = BID_NOTICE_ID,
        targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
        businessType = BidType.CONSTRUCTION,
        selectedNextCheckAt = NEXT_CHECK_AT,
        requestKey = AUTOMATIC_REQUEST_KEY,
        sourcePayloadId = sourcePayloadId,
        externalFailureEventId = externalFailureEventId,
    )

    private fun manualCommand(): BidNoticeBaseAmountSourcePayloadIngestCommand =
        bidNoticeCommand().copy(
            requestKey =
                BidNoticeBaseAmountManualRequestKey.requestKey(
                    COLLECTION_RUN_ID,
                    BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                    BID_NOTICE_ID,
                ),
            targetBidNoticeId = BID_NOTICE_ID,
            nextCheckAt = null,
            manualCollectionRequestId = MANUAL_REQUEST_ID,
            manualProcessingToken = MANUAL_PROCESSING_TOKEN,
        )

    private fun manualRecord() =
        BidNoticeBaseAmountManualCollectionRecord(
            requestId = MANUAL_REQUEST_ID,
            manualExecutionId = UUID.fromString("c34438c1-8f4a-4ed3-9770-5dd65c98d283"),
            idempotencyKey = "operator-request-1",
            bidNoticeId = BID_NOTICE_ID,
            bidNtceNo = "2026070001",
            bidNtceOrd = "00",
            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            status = BidNoticeBaseAmountManualCollectionStatus.PROCESSING,
            collectionRunId = COLLECTION_RUN_ID,
            requestKey = manualCommand().requestKey,
            processingJobId = null,
            processingToken = MANUAL_PROCESSING_TOKEN,
            processingStartedAt = OffsetDateTime.parse("2026-07-25T10:20:00+09:00"),
            createdAt = OffsetDateTime.parse("2026-07-25T10:00:00+09:00"),
            requestedByPrincipal = "test-operator",
            requestedByOperatorId = null,
            completedAt = null,
        )

    private fun jobResult(
        duplicate: Boolean,
        status: NaraSourcePayloadJobStatus = NaraSourcePayloadJobStatus.RECEIVED,
        deletedAt: OffsetDateTime? = null,
    ): NaraSourcePayloadJobInsertResult =
        NaraSourcePayloadJobInsertResult(
            jobId = JOB_ID,
            payloadType = NaraSourcePayloadType.BASE_AMOUNT,
            requestKey = REQUEST_KEY,
            status = status,
            itemCount = 0,
            succeededItemCount = 0,
            failedItemCount = 0,
            excludedItemCount = 0,
            duplicate = duplicate,
            deletedAt = deletedAt,
            collectionRunId = COLLECTION_RUN_ID,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            pageNo = 1,
        )

    private fun savedResult(
        fetchedAt: OffsetDateTime = OffsetDateTime.parse("2026-07-25T10:20:00+09:00"),
        payloadJson: JsonNode = payloadWithItems("[]"),
    ): BidNoticeBaseAmountSourcePayloadResult =
        BidNoticeBaseAmountSourcePayloadResult(
            id = SOURCE_PAYLOAD_ID,
            processingJobId = JOB_ID,
            collectionRunId = COLLECTION_RUN_ID,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
            requestKey = REQUEST_KEY,
            requestParams = requestParams(),
            targetBidNoticeId = null,
            requestedBidNtceNo = null,
            requestedBidNtceOrd = null,
            itemCount = 0,
            payloadJson = payloadJson,
            fetchedAt = fetchedAt,
        )

    private fun payloadWithItems(items: String): JsonNode = jsonMapper.readTree("""{"response":{"body":{"items":{"item":$items}}}}""")

    private fun requestParams(): JsonNode = jsonMapper.readTree("""{"pageNo":1,"numOfRows":100}""")

    private fun assertError(
        expected: ErrorCode,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(expected)
            }
    }

    private inner class FakeSourcePayloadPort : BidNoticeBaseAmountSourcePayloadPort {
        var insertedCommandOrNull: BidNoticeBaseAmountSourcePayloadInsertCommand? = null
        val insertedCommand: BidNoticeBaseAmountSourcePayloadInsertCommand
            get() = requireNotNull(insertedCommandOrNull)
        var foundResult: BidNoticeBaseAmountSourcePayloadResult? = savedResult()
        var findCalls: Int = 0

        override fun insert(command: BidNoticeBaseAmountSourcePayloadInsertCommand): BidNoticeBaseAmountSourcePayloadResult {
            insertedCommandOrNull = command
            return BidNoticeBaseAmountSourcePayloadResult(
                id = SOURCE_PAYLOAD_ID,
                processingJobId = command.processingJobId,
                collectionRunId = command.collectionRunId,
                collectionOperation = command.collectionOperation,
                sourceOperation = command.sourceOperation,
                businessType = command.businessType,
                requestScope = command.requestScope,
                requestKey = command.requestKey,
                requestParams = command.requestParams,
                targetBidNoticeId = command.targetBidNoticeId,
                requestedBidNtceNo = command.requestedBidNtceNo,
                requestedBidNtceOrd = command.requestedBidNtceOrd,
                manualCollectionRequestId = command.manualCollectionRequestId,
                itemCount = command.itemCount,
                payloadJson = command.payloadJson,
                fetchedAt = command.fetchedAt,
            )
        }

        override fun findByProcessingJobId(processingJobId: Long): BidNoticeBaseAmountSourcePayloadResult? {
            findCalls += 1
            return foundResult
        }

        override fun findComponentDefinitions(): List<BidNoticeAValueComponentDefinitionResult> = error("이 테스트에서는 component 정의를 조회하지 않습니다.")
    }

    private inner class FakeProcessingJobPort : NaraSourcePayloadProcessingJobPort {
        var existingJob: NaraSourcePayloadJobInsertResult? = null
        var existingJobForUpdate: NaraSourcePayloadJobInsertResult? = null
        var insertedCommandOrNull: NaraSourcePayloadJobInsertCommand? = null
        val insertedCommand: NaraSourcePayloadJobInsertCommand
            get() = requireNotNull(insertedCommandOrNull)

        override fun findByRequestKeyIncludingDeleted(requestKey: String): NaraSourcePayloadJobInsertResult? = existingJob

        override fun findByRequestKeyIncludingDeletedForUpdate(requestKey: String): NaraSourcePayloadJobInsertResult? = existingJobForUpdate

        override fun insertIfAbsent(command: NaraSourcePayloadJobInsertCommand): NaraSourcePayloadJobInsertResult {
            insertedCommandOrNull = command
            return jobResult(duplicate = false).copy(
                requestKey = command.requestKey,
                collectionRunId = command.collectionRunId,
                collectionOperation = command.collectionOperation,
                pageNo = command.pageNo,
                itemCount = command.itemCount,
            )
        }

        override fun findPayloadType(jobId: Long): NaraSourcePayloadType? = unsupported()

        override fun findRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> = unsupported()

        override fun findExhaustedRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> = unsupported()

        override fun findExhaustedRecoveryCandidateForUpdate(
            command: ExhaustedFailureCommand,
        ): NaraSourcePayloadJobExhaustedCandidateResult? = unsupported()

        override fun markExhaustedRecoveryCandidateFailed(command: ExhaustedFailureCommand): Boolean = unsupported()

        override fun claim(command: NaraSourcePayloadJobClaimCommand): NaraSourcePayloadJobClaimResult? = unsupported()

        override fun findClaimForUpdate(
            jobId: Long,
            processingToken: UUID,
        ): NaraSourcePayloadJobClaimResult? = unsupported()

        override fun complete(command: NaraSourcePayloadJobCompleteCommand): Boolean = unsupported()

        override fun markRetryWait(command: NaraSourcePayloadJobMarkRetryWaitCommand): Boolean = unsupported()

        override fun markFailed(command: NaraSourcePayloadJobMarkFailedCommand): Boolean = unsupported()

        private fun <T> unsupported(): T = error("이 테스트에서 호출하지 않는 공통 Job 포트 메서드입니다.")
    }

    private class RecordingEventPublisher : ApplicationEventPublisher {
        val events = mutableListOf<Any>()

        override fun publishEvent(event: Any) {
            events += event
        }
    }

    companion object {
        private const val COLLECTION_RUN_ID = 700L
        private const val JOB_ID = 701L
        private const val SOURCE_PAYLOAD_ID = 702L
        private const val BID_NOTICE_ID = 10L
        private const val MANUAL_REQUEST_ID = 703L
        private const val REQUEST_KEY = "base-amount:window:202607251020:1"
        private val NEXT_CHECK_AT = OffsetDateTime.parse("2026-07-25T10:10:00+09:00")
        private val SAVED_AT = OffsetDateTime.parse("2026-07-25T10:30:00+09:00")
        private val AUTOMATIC_REQUEST_KEY =
            BidNoticeBaseAmountAutomaticRequestKey.create(
                COLLECTION_RUN_ID,
                BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                BID_NOTICE_ID,
                NEXT_CHECK_AT,
            )
        private val MANUAL_PROCESSING_TOKEN = UUID.fromString("456d43ef-319a-46d6-8ebd-256e475f9a16")
    }
}
