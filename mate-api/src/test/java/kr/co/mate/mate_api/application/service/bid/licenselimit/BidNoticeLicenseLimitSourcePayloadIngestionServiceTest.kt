package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.licenselimit.event.BidNoticeLicenseLimitSourcePayloadReceivedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.context.ApplicationEventPublisher
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

class BidNoticeLicenseLimitSourcePayloadIngestionServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val sourcePayloadPort = mock(BidNoticeLicenseLimitSourcePayloadPort::class.java)
    private val processingJobPort = mock(NaraSourcePayloadProcessingJobPort::class.java)
    private val operationAcceptancePort = mock(NaraCollectionRunOperationAcceptancePort::class.java)
    private val eventPublisher = mock(ApplicationEventPublisher::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-07-15T01:00:00Z"), ZoneId.of("Asia/Seoul"))
    private lateinit var service: BidNoticeLicenseLimitSourcePayloadIngestionService

    @BeforeEach
    fun setUp() {
        service =
            BidNoticeLicenseLimitSourcePayloadIngestionService(
                sourcePayloadPort = sourcePayloadPort,
                processingJobPort = processingJobPort,
                operationAcceptancePort = operationAcceptancePort,
                eventPublisher = eventPublisher,
                clock = clock,
                fence =
                    kr.co.mate.mate_api.application.service.bid.collectionrange
                        .ingestionOnlyFence(),
            )
    }

    @Test
    @DisplayName("신규 WINDOW 요청은 LICENSE_LIMIT Job과 원문을 저장하고 이벤트를 발행한다")
    fun ingest_newWindowRequest_savesLicenseLimitJobAndPayloadAndPublishesEvent() {
        val command = windowCommand()
        var capturedJobCommand: NaraSourcePayloadJobInsertCommand? = null
        var capturedEvent: MateEvent<*>? = null
        `when`(operationAcceptancePort.lockForPayloadIngestion(10L, NaraCollectionRunOperation.LICENSE_LIMIT))
            .thenReturn(NaraCollectionRunOperationStatus.PENDING)
        `when`(processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey)).thenReturn(null)
        doAnswer { invocation ->
            capturedJobCommand = invocation.getArgument(0)
            job()
        }.`when`(processingJobPort).insertIfAbsent(anyJobCommand())
        `when`(sourcePayloadPort.insert(anyPayloadCommand())).thenReturn(sourcePayload())
        doAnswer { invocation ->
            capturedEvent = invocation.getArgument(0)
            null
        }.`when`(eventPublisher).publishEvent(any(Any::class.java))

        val result = service.ingest(command)

        assertThat(requireNotNull(capturedJobCommand).payloadType).isEqualTo(NaraSourcePayloadType.LICENSE_LIMIT)
        assertThat(requireNotNull(capturedJobCommand).pageNo).isEqualTo(1)
        assertThat(result.status).isEqualTo(NaraSourcePayloadJobStatus.RECEIVED)
        assertThat(result.receivedItemCount).isEqualTo(2)
        assertThat(result.succeededItemCount).isZero()
        assertThat(result.failedItemCount).isZero()
        assertThat(result.duplicate).isFalse()

        assertThat((requireNotNull(capturedEvent).payload as BidNoticeLicenseLimitSourcePayloadReceivedPayload).jobId).isEqualTo(101L)
    }

    @Test
    @DisplayName("terminal operation의 기존 request key는 기존 Job 결과를 멱등 반환하고 이벤트를 발행하지 않는다")
    fun ingest_terminalOperationExistingRequest_returnsDuplicateWithoutEvent() {
        val command = windowCommand()
        val existingJob =
            job(
                status = NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
                succeededItemCount = 1,
                failedItemCount = 1,
                duplicate = true,
            )
        `when`(operationAcceptancePort.lockForPayloadIngestion(10L, NaraCollectionRunOperation.LICENSE_LIMIT))
            .thenReturn(NaraCollectionRunOperationStatus.COMPLETED)
        `when`(processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey)).thenReturn(existingJob)
        `when`(sourcePayloadPort.findByProcessingJobId(101L)).thenReturn(sourcePayload())

        val result = service.ingest(command)

        assertThat(result.status).isEqualTo(NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
        assertThat(result.succeededItemCount).isEqualTo(1)
        assertThat(result.failedItemCount).isEqualTo(1)
        assertThat(result.duplicate).isTrue()
        verify(processingJobPort, never()).insertIfAbsent(anyJobCommand())
        verifyNoInteractions(eventPublisher)
    }

    @Test
    @DisplayName("PROCESSING과 RETRY_WAIT Job의 중복 응답 상태는 RECEIVED다")
    fun ingest_inProgressDuplicate_mapsStatusToReceived() {
        val command = bidNoticeCommand()
        listOf(NaraSourcePayloadJobStatus.PROCESSING, NaraSourcePayloadJobStatus.RETRY_WAIT).forEach { status ->
            `when`(
                processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey),
            ).thenReturn(
                job(status = status, duplicate = true).copy(
                    collectionRunId = null,
                    collectionOperation = null,
                ),
            )
            `when`(
                sourcePayloadPort.findByProcessingJobId(101L),
            ).thenReturn(
                sourcePayload(requestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE),
            )

            assertThat(service.ingest(command).status).isEqualTo(NaraSourcePayloadJobStatus.RECEIVED)
        }
    }

    @Test
    @DisplayName("terminal operation의 신규 request key는 접수를 거부한다")
    fun ingest_terminalOperationNewRequest_rejects() {
        val command = windowCommand()
        `when`(operationAcceptancePort.lockForPayloadIngestion(10L, NaraCollectionRunOperation.LICENSE_LIMIT))
            .thenReturn(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        `when`(processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey)).thenReturn(null)

        assertThatThrownBy { service.ingest(command) }.isInstanceOf(MateException::class.java)
        verify(processingJobPort, never()).insertIfAbsent(anyJobCommand())
    }

    @Test
    @DisplayName("기존 request key가 다른 Job 유형이면 정합성 오류로 거부한다")
    fun ingest_existingRequestWithDifferentPayloadType_rejects() {
        val command = bidNoticeCommand()
        `when`(processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey))
            .thenReturn(job().copy(payloadType = NaraSourcePayloadType.PARTICIPATION_REGION, duplicate = true))

        assertThatThrownBy { service.ingest(command) }.isInstanceOf(MateException::class.java)
        verifyNoInteractions(sourcePayloadPort)
    }

    @Test
    @DisplayName("BID_NOTICE 요청에 공고번호가 없으면 입력 오류로 거부한다")
    fun ingest_bidNoticeWithoutNoticeNo_rejects() {
        assertThatThrownBy { service.ingest(bidNoticeCommand().copy(bidNtceNo = null)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        verifyNoInteractions(processingJobPort)
    }

    @Test
    @DisplayName("BID_NOTICE 요청에 차수가 없으면 입력 오류로 거부한다")
    fun ingest_bidNoticeWithoutNoticeOrd_rejects() {
        assertThatThrownBy { service.ingest(bidNoticeCommand().copy(bidNtceOrd = null)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        verifyNoInteractions(processingJobPort)
    }

    @Test
    @DisplayName("WINDOW 요청에 수집 실행 정보가 없으면 입력 오류로 거부한다")
    fun ingest_windowWithoutCollectionRun_rejects() {
        assertThatThrownBy {
            service.ingest(windowCommand().copy(collectionRunId = null, collectionOperation = null))
        }.isInstanceOfSatisfying(MateException::class.java) { exception ->
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        verifyNoInteractions(processingJobPort)
    }

    @Test
    @DisplayName("면허제한이 아닌 수집 작업으로 WINDOW 요청하면 입력 오류로 거부한다")
    fun ingest_windowWithWrongCollectionOperation_rejects() {
        assertThatThrownBy {
            service.ingest(
                windowCommand().copy(collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION),
            )
        }.isInstanceOfSatisfying(MateException::class.java) { exception ->
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        verifyNoInteractions(processingJobPort)
    }

    @Test
    @DisplayName("기존 Job에 연결된 원문이 없으면 내부 정합성 오류로 거부한다")
    fun ingest_existingJobWithoutSourcePayload_rejects() {
        val command = bidNoticeCommand()
        `when`(processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey)).thenReturn(job())
        `when`(sourcePayloadPort.findByProcessingJobId(101L)).thenReturn(null)

        assertThatThrownBy { service.ingest(command) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
        verifyNoInteractions(eventPublisher)
    }

    @Test
    @DisplayName("기존 Job과 원문의 연결 ID가 다르면 내부 정합성 오류로 거부한다")
    fun ingest_existingJobWithMismatchedSourcePayload_rejects() {
        val command = bidNoticeCommand()
        `when`(processingJobPort.findByRequestKeyIncludingDeleted(command.requestKey)).thenReturn(job())
        `when`(sourcePayloadPort.findByProcessingJobId(101L))
            .thenReturn(sourcePayload(processingJobId = 999L))

        assertThatThrownBy { service.ingest(command) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
        verifyNoInteractions(eventPublisher)
    }

    @ParameterizedTest
    @ValueSource(strings = ["{}", "{\"pageNo\":0}", "{\"pageNo\":-1}", "{\"pageNo\":\"wrong\"}"])
    @DisplayName("WINDOW pageNo는 1 이상의 정수여야 한다")
    fun ingest_invalidWindowPageNo_rejects(requestParams: String) {
        val command = windowCommand().copy(requestParams = json(requestParams))

        assertThatThrownBy { service.ingest(command) }.isInstanceOf(MateException::class.java)
        verifyNoInteractions(processingJobPort)
    }

    private fun windowCommand(): BidNoticeLicenseLimitSourcePayloadIngestCommand =
        BidNoticeLicenseLimitSourcePayloadIngestCommand(
            source = "NARA",
            operation = "getBidPblancListInfoLicenseLimit",
            requestKey = REQUEST_KEY,
            bidNtceNo = null,
            bidNtceOrd = null,
            requestParams = json("""{"pageNo":1}"""),
            payloadJson = payloadJson(),
            fetchedAt = SAVED_AT,
            requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
            collectionRunId = 10L,
            collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
        )

    private fun bidNoticeCommand(): BidNoticeLicenseLimitSourcePayloadIngestCommand =
        windowCommand().copy(
            bidNtceNo = "20260700001",
            bidNtceOrd = "00",
            requestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE,
            collectionRunId = null,
            collectionOperation = null,
        )

    private fun job(
        status: NaraSourcePayloadJobStatus = NaraSourcePayloadJobStatus.RECEIVED,
        succeededItemCount: Int = 0,
        failedItemCount: Int = 0,
        duplicate: Boolean = false,
    ): NaraSourcePayloadJobInsertResult =
        NaraSourcePayloadJobInsertResult(
            jobId = 101L,
            payloadType = NaraSourcePayloadType.LICENSE_LIMIT,
            requestKey = REQUEST_KEY,
            status = status,
            itemCount = 2,
            succeededItemCount = succeededItemCount,
            failedItemCount = failedItemCount,
            excludedItemCount = 0,
            duplicate = duplicate,
            deletedAt = null,
            collectionRunId = 10L,
            collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
            pageNo = 1,
        )

    private fun sourcePayload(
        processingJobId: Long = 101L,
        requestScope: BidNoticeLicenseLimitRequestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
    ): BidNoticeLicenseLimitSourcePayloadResult =
        BidNoticeLicenseLimitSourcePayloadResult(
            id = 201L,
            processingJobId = processingJobId,
            requestKey = REQUEST_KEY,
            bidNtceNo = if (requestScope == BidNoticeLicenseLimitRequestScope.BID_NOTICE) "20260700001" else null,
            bidNtceOrd = if (requestScope == BidNoticeLicenseLimitRequestScope.BID_NOTICE) "00" else null,
            requestParams = json("""{"pageNo":1}"""),
            payloadJson = payloadJson(),
            fetchedAt = SAVED_AT,
            requestScope = requestScope,
            collectionRunId = if (requestScope == BidNoticeLicenseLimitRequestScope.WINDOW) 10L else null,
            collectionOperation =
                if (requestScope == BidNoticeLicenseLimitRequestScope.WINDOW) {
                    NaraCollectionRunOperation.LICENSE_LIMIT
                } else {
                    null
                },
            itemCount = 2,
        )

    private fun payloadJson(): JsonNode =
        json(
            """
            {"response":{"header":{"resultCode":"00"},"body":{"items":{"item":[{},{}]}}}}
            """.trimIndent(),
        )

    private fun json(value: String): JsonNode = jsonMapper.readTree(value)

    @Suppress("UNCHECKED_CAST")
    private fun anyJobCommand(): NaraSourcePayloadJobInsertCommand =
        any(NaraSourcePayloadJobInsertCommand::class.java) ?: jobCommandPlaceholder()

    @Suppress("UNCHECKED_CAST")
    private fun anyPayloadCommand(): BidNoticeLicenseLimitSourcePayloadInsertCommand =
        any(BidNoticeLicenseLimitSourcePayloadInsertCommand::class.java) ?: payloadCommandPlaceholder()

    private fun jobCommandPlaceholder(): NaraSourcePayloadJobInsertCommand =
        NaraSourcePayloadJobInsertCommand(
            payloadType = NaraSourcePayloadType.LICENSE_LIMIT,
            requestKey = REQUEST_KEY,
            collectionRunId = 10L,
            collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
            pageNo = 1,
            itemCount = 2,
            savedAt = SAVED_AT,
        )

    private fun payloadCommandPlaceholder(): BidNoticeLicenseLimitSourcePayloadInsertCommand =
        BidNoticeLicenseLimitSourcePayloadInsertCommand(
            processingJobId = 101L,
            source = "NARA",
            operation = "getBidPblancListInfoLicenseLimit",
            requestKey = REQUEST_KEY,
            bidNtceNo = null,
            bidNtceOrd = null,
            requestParams = json("{}"),
            payloadJson = payloadJson(),
            fetchedAt = SAVED_AT,
            itemCount = 2,
            savedAt = SAVED_AT,
        )

    private companion object {
        private const val REQUEST_KEY = "nara-license-limit:window:page=1"
        private val SAVED_AT = OffsetDateTime.parse("2026-07-15T10:00:00+09:00")
    }
}
