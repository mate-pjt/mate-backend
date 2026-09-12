package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.event.BidNoticeListSourcePayloadReceivedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.event.MateEventType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.context.ApplicationEventPublisher
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

class BidNoticeListSourcePayloadIngestionServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val clock = Clock.fixed(Instant.parse("2026-06-18T00:00:00Z"), ZoneId.of("Asia/Seoul"))
    private lateinit var repository: FakeSourcePayloadIngestionPort
    private lateinit var processingJobPort: NaraSourcePayloadProcessingJobPort
    private var insertedJobCommand: NaraSourcePayloadJobInsertCommand? = null
    private var operationStatus = NaraCollectionRunOperationStatus.PENDING
    private val operationAcceptancePort =
        NaraCollectionRunOperationAcceptancePort { _, _ -> operationStatus }
    private lateinit var jobResult: NaraSourcePayloadJobInsertResult
    private lateinit var eventPublisher: RecordingApplicationEventPublisher
    private lateinit var service: BidNoticeListSourcePayloadIngestionService

    @BeforeEach
    fun setUp() {
        repository = FakeSourcePayloadIngestionPort()
        insertedJobCommand = null
        processingJobPort = createProcessingJobPort()
        stubJob()
        eventPublisher = RecordingApplicationEventPublisher()
        service =
            BidNoticeListSourcePayloadIngestionService(
                BidNoticeListSourcePayloadIngestionFinalizer(
                    repository,
                    processingJobPort,
                    operationAcceptancePort,
                    eventPublisher,
                    clock,
                    org.mockito.Mockito.mock(
                        kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePagePort::class.java,
                    ),
                    org.mockito.Mockito.mock(
                        kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePort::class.java,
                    ),
                    org.mockito.Mockito.mock(
                        kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService::class.java,
                    ) {
                        if (it.method.name == "beginForRun") {
                            org.mockito.Mockito.mock(
                                kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeLockedWriteContext::class.java,
                            )
                        } else {
                            null
                        }
                    },
                ),
                kr.co.mate.mate_api.adapter.out.persistence.bid.collectioncoverage
                    .NaraCollectionCoverageMetadataParser(),
                org.mockito.Mockito.mock(
                    kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePort::class.java,
                ),
            )
    }

    @DisplayName("신규 요청이면 API 요청을 저장 command로 변환해 repository에 전달한다")
    @Test
    fun ingest_newRequest_convertsRequestToInsertCommand() {
        repository.result =
            insertResult(duplicate = false).copy(
                collectionMode = SourceCollectionMode.BACKFILL.name,
            )
        val command =
            createCommand(
                payloadJson = payloadWithItem("""[{"id":1},{"id":2}]"""),
                fetchedAt = "2026-06-17T18:00:00Z",
                collectionMode = SourceCollectionMode.BACKFILL,
            )

        val response = service.ingest(command)

        assertThat(repository.command.source).isEqualTo(command.source)
        assertThat(repository.command.operation).isEqualTo(command.operation)
        assertThat(repository.command.collectionMode).isEqualTo(SourceCollectionMode.BACKFILL)
        assertThat(repository.command.requestKey).isEqualTo(command.requestKey)
        assertThat(repository.command.requestParams).isEqualTo(command.requestParams)
        assertThat(repository.command.payloadJson).isEqualTo(command.payloadJson)
        assertThat(repository.command.itemCount).isEqualTo(2)
        assertThat(repository.command.processingJobId).isEqualTo(JOB_ID)
        assertThat(repository.command.fetchedAt).isEqualTo(OffsetDateTime.parse("2026-06-18T03:00:00+09:00"))
        assertThat(response.id).isEqualTo(11L)
        assertThat(response.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(response.status).isEqualTo(NaraSourcePayloadJobStatus.RECEIVED)
        assertThat(response.duplicate).isFalse()
        assertThat(eventPublisher.events).hasSize(1)
    }

    @DisplayName("공사·물품·용역 operation은 공통 Job의 정확한 업무 유형으로 저장한다")
    @ParameterizedTest
    @MethodSource("operationBusinessTypes")
    fun ingest_supportedOperation_passesDerivedBusinessTypeToJob(
        operation: NaraSourceOperation,
        expectedBusinessType: BidType,
    ) {
        stubJob(businessType = expectedBusinessType)
        repository.result =
            insertResult(duplicate = false).copy(
                sourceOperation = operation.name,
            )

        service.ingest(createCommand(operation = operation))

        assertThat(insertedJobCommand?.businessType).isEqualTo(expectedBusinessType)
        assertThat(repository.command.operation).isEqualTo(operation)
    }

    @DisplayName("공식 inqryDiv 문자열과 정수는 공통 Job 조회 기준으로 변환한다")
    @ParameterizedTest(name = "requestParams={0}, queryType={1}")
    @MethodSource("validQueryTypes")
    fun ingest_officialQueryType_passesMappedQueryTypeToJob(
        requestParams: String,
        expected: NaraBidNoticeQueryType,
    ) {
        val parsedRequestParams = jsonMapper.readTree(requestParams)
        repository.result = insertResult(duplicate = false).copy(requestParams = parsedRequestParams)

        service.ingest(createCommand(requestParams = parsedRequestParams))

        assertThat(insertedJobCommand?.queryType).isEqualTo(expected)
    }

    @DisplayName("비공식 inqryDiv는 Job과 원문을 저장하거나 이벤트를 발행하지 않고 거부한다")
    @ParameterizedTest(name = "requestParams={0}")
    @MethodSource("invalidQueryTypes")
    fun ingest_invalidQueryType_rejectsBeforeWrites(requestParams: String) {
        val exception =
            assertThrows<MateException> {
                service.ingest(createCommand(requestParams = jsonMapper.readTree(requestParams)))
            }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(insertedJobCommand).isNull()
        assertThat(repository.commandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("같은 requestKey의 기존 Job과 조회 기준이 다르면 중복 성공으로 숨기지 않는다")
    @Test
    fun ingest_existingRequestKeyWithDifferentQueryType_rejectsConsistencyMismatch() {
        stubJob(
            duplicate = true,
            queryType = NaraBidNoticeQueryType.CHANGED_AT,
        )

        val exception = assertThrows<MateException> { service.ingest(createCommand()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(repository.commandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("같은 requestKey의 기존 Job 업무 유형이 operation과 다르면 중복 성공으로 숨기지 않는다")
    @Test
    fun ingest_existingRequestKeyWithDifferentBusinessType_rejectsConsistencyMismatch() {
        stubJob(duplicate = true, businessType = BidType.GOODS)

        val exception = assertThrows<MateException> { service.ingest(createCommand()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(repository.commandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("같은 requestKey의 기존 원문 operation이 현재 요청과 다르면 중복 성공으로 숨기지 않는다")
    @Test
    fun ingest_existingRequestKeyWithDifferentSourceOperation_rejectsConsistencyMismatch() {
        stubJob(duplicate = true)
        repository.result =
            insertResult(duplicate = true).copy(
                sourceOperation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_THNG.name,
            )

        val exception = assertThrows<MateException> { service.ingest(createCommand()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(repository.commandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("신규 저장이면 source payload received 이벤트를 발행한다")
    @Test
    fun ingest_newRequest_publishesSourcePayloadReceivedEvent() {
        repository.result = insertResult(id = 21L, duplicate = false)

        service.ingest(createCommand())

        val event = eventPublisher.events.single() as MateEvent<*>

        assertThat(event.eventType).isEqualTo(MateEventType.SOURCE_PAYLOAD_RECEIVED)
        assertThat(event.occurredAt).isEqualTo(clock.instant())
        assertThat(event.payload).isEqualTo(BidNoticeListSourcePayloadReceivedPayload(jobId = JOB_ID))
    }

    @DisplayName("port가 duplicate 결과를 반환하면 서비스 응답도 duplicate 성공으로 반환한다")
    @Test
    fun ingest_duplicateResult_returnsDuplicateResponse() {
        repository.result = insertResult(id = 12L, duplicate = true)
        stubJob(duplicate = true)

        val response = service.ingest(createCommand())

        assertThat(response.id).isEqualTo(12L)
        assertThat(response.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(response.status).isEqualTo(NaraSourcePayloadJobStatus.RECEIVED)
        assertThat(response.duplicate).isTrue()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("기존 payload의 처리 상태는 duplicate 응답에 그대로 유지된다")
    @ParameterizedTest
    @EnumSource(
        value = NaraSourcePayloadJobStatus::class,
        names = ["PROCESSED", "FAILED"],
    )
    fun ingest_duplicateResult_preservesExistingStatus(status: NaraSourcePayloadJobStatus) {
        repository.result = insertResult(id = 13L, duplicate = true)
        stubJob(status = status, duplicate = true)

        val response = service.ingest(createCommand())

        assertThat(response.status).isEqualTo(status)
        assertThat(response.duplicate).isTrue()
    }

    @DisplayName("terminal operation의 기존 requestKey는 멱등 결과를 반환하고 이벤트를 발행하지 않는다")
    @ParameterizedTest
    @EnumSource(
        value = NaraCollectionRunOperationStatus::class,
        names = ["COMPLETED", "PARTIALLY_FAILED", "FAILED"],
    )
    fun ingest_terminalOperationWithExistingRequestKey_returnsDuplicate(status: NaraCollectionRunOperationStatus) {
        operationStatus = status
        repository.result =
            insertResult(duplicate = true).copy(
                collectionRunId = 101,
                collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            )
        stubJob(
            duplicate = true,
            collectionRunId = 101,
            collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
        )

        val response =
            service.ingest(
                createCommand(
                    collectionRunId = 101,
                    collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                ),
            )

        assertThat(response.duplicate).isTrue()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("terminal operation의 신규 requestKey는 Job과 원문을 저장하지 않고 거부한다")
    @ParameterizedTest
    @EnumSource(
        value = NaraCollectionRunOperationStatus::class,
        names = ["COMPLETED", "PARTIALLY_FAILED", "FAILED"],
    )
    fun ingest_terminalOperationWithNewRequestKey_rejects(status: NaraCollectionRunOperationStatus) {
        operationStatus = status

        assertThatThrownBy {
            service.ingest(
                createCommand(
                    collectionRunId = 101,
                    collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(repository.commandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("삭제된 기존 Job의 requestKey는 operation 상태와 관계없이 재사용을 거부한다")
    @Test
    fun ingest_deletedExistingJob_rejectsReuse() {
        operationStatus = NaraCollectionRunOperationStatus.COMPLETED
        stubJob(duplicate = true, deletedAt = OffsetDateTime.parse("2026-06-18T04:00:00+09:00"))

        assertThatThrownBy {
            service.ingest(
                createCommand(
                    collectionRunId = 101,
                    collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                ),
            )
        }.isInstanceOf(MateException::class.java)
    }

    @DisplayName("item이 객체이면 비어 있거나 내용이 있어도 itemCount를 1로 계산한다")
    @ParameterizedTest
    @ValueSource(strings = ["{}", """{"id":1}"""])
    fun ingest_objectItem_calculatesItemCountOne(itemJson: String) {
        service.ingest(createCommand(payloadJson = payloadWithItem(itemJson)))

        assertThat(repository.command.itemCount).isEqualTo(1)
    }

    @DisplayName("item이 빈 배열이면 itemCount를 0으로 계산한다")
    @Test
    fun ingest_emptyArrayItem_calculatesItemCountZero() {
        service.ingest(createCommand(payloadJson = payloadWithItem("[]")))

        assertThat(repository.command.itemCount).isZero()
    }

    @DisplayName("item이 없거나 null 또는 scalar이면 itemCount를 0으로 계산한다")
    @ParameterizedTest
    @ValueSource(
        strings = [
            "{}",
            """{"response":{}}""",
            """{"response":{"body":{}}}""",
            """{"response":{"body":{"items":{}}}}""",
            """{"response":{"body":{"items":{"item":null}}}}""",
            """{"response":{"body":{"items":{"item":"unexpected"}}}}""",
            """{"response":{"body":{"items":{"item":37}}}}""",
            """{"response":{"body":{"items":{"item":true}}}}""",
        ],
    )
    fun ingest_nonCollectionItem_calculatesItemCountZero(payload: String) {
        service.ingest(createCommand(payloadJson = jsonMapper.readTree(payload)))

        assertThat(repository.command.itemCount).isZero()
    }

    @DisplayName("동일한 순간의 서로 다른 offset은 같은 애플리케이션 표준 시간으로 전달한다")
    @ParameterizedTest
    @ValueSource(
        strings = [
            "2026-06-18T03:00:00+09:00",
            "2026-06-17T18:00:00Z",
            "2026-06-17T14:00:00-04:00",
        ],
    )
    fun ingest_sameInstantWithDifferentOffsets_passesSameApplicationFetchedAt(fetchedAt: String) {
        service.ingest(createCommand(fetchedAt = fetchedAt))

        assertThat(repository.command.fetchedAt).isEqualTo(OffsetDateTime.parse("2026-06-18T03:00:00+09:00"))
    }

    @DisplayName("수집 실행 정보가 함께 들어오면 저장 command에 그대로 전달한다")
    @Test
    fun ingest_collectionRunContext_passesRunAndOperation() {
        repository.result =
            insertResult(duplicate = false).copy(
                collectionRunId = 101,
                collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            )

        service.ingest(
            createCommand(
                collectionRunId = 101,
                collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            ),
        )

        assertThat(repository.command.collectionRunId).isEqualTo(101)
        assertThat(repository.command.collectionOperation).isEqualTo(NaraCollectionRunOperation.BID_NOTICE_LIST)
    }

    @DisplayName("collectionRunId와 collectionOperation 중 하나만 있으면 입력 오류로 거부한다")
    @Test
    fun ingest_incompleteCollectionRunContext_throwsMateException() {
        assertThatThrownBy {
            service.ingest(createCommand(collectionRunId = 101))
        }.isInstanceOf(MateException::class.java)

        assertThat(repository.commandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("공고 목록 원문 JSON 저장은 collectionOperation으로 BID_NOTICE_LIST만 허용한다")
    @Test
    fun ingest_collectionOperationNotBidNoticeList_throwsMateException() {
        assertThatThrownBy {
            service.ingest(
                createCommand(
                    collectionRunId = 101,
                    collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(repository.commandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("WINDOW 요청의 pageNo가 없거나 양의 정수 표현이 아니면 입력 오류로 거부한다")
    @ParameterizedTest(name = "pageNo={0}")
    @MethodSource("invalidWindowPageNos")
    fun ingest_invalidWindowPageNo_throwsMateException(requestParams: String) {
        assertThatThrownBy {
            service.ingest(
                createCommand(
                    collectionRunId = 101,
                    collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                    requestParams = jsonMapper.readTree(requestParams),
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(repository.commandOrNull).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    private fun createCommand(
        operation: NaraSourceOperation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
        payloadJson: JsonNode = payloadWithItem("[]"),
        fetchedAt: String = "2026-06-18T03:00:00+09:00",
        collectionMode: SourceCollectionMode = SourceCollectionMode.INCREMENTAL,
        collectionRunId: Long? = null,
        collectionOperation: NaraCollectionRunOperation? = null,
        requestParams: JsonNode = requestParams(),
    ): BidNoticeListSourcePayloadIngestCommand =
        BidNoticeListSourcePayloadIngestCommand(
            source = "NARA",
            operation = operation,
            collectionMode = collectionMode,
            requestKey = REQUEST_KEY,
            requestParams = requestParams,
            payloadJson = payloadJson,
            fetchedAt = OffsetDateTime.parse(fetchedAt),
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation,
        )

    private fun requestParams(): JsonNode = jsonMapper.readTree("""{"inqryDiv":"1","pageNo":1,"numOfRows":100}""")

    private fun payloadWithItem(itemJson: String): JsonNode = jsonMapper.readTree("""{"response":{"body":{"items":{"item":$itemJson}}}}""")

    private fun insertResult(
        id: Long = 11L,
        duplicate: Boolean,
    ): BidNoticeListSourcePayloadResult =
        BidNoticeListSourcePayloadResult(
            id = id,
            processingJobId = JOB_ID,
            requestKey = REQUEST_KEY,
            payloadJson = payloadWithItem("[]"),
            itemCount = 0,
            collectionRunId = null,
            collectionOperation = null,
            duplicate = duplicate,
            source = "NARA",
            sourceOperation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK.name,
            collectionMode = SourceCollectionMode.INCREMENTAL.name,
            requestParams = requestParams(),
        )

    private fun stubJob(
        status: NaraSourcePayloadJobStatus = NaraSourcePayloadJobStatus.RECEIVED,
        duplicate: Boolean = false,
        deletedAt: OffsetDateTime? = null,
        collectionRunId: Long? = null,
        collectionOperation: NaraCollectionRunOperation? = null,
        queryType: NaraBidNoticeQueryType = NaraBidNoticeQueryType.REGISTERED_AT,
        businessType: BidType = BidType.CONSTRUCTION,
    ) {
        jobResult =
            NaraSourcePayloadJobInsertResult(
                jobId = JOB_ID,
                payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
                requestKey = REQUEST_KEY,
                status = status,
                itemCount = 0,
                succeededItemCount = 0,
                failedItemCount = 0,
                excludedItemCount = 0,
                duplicate = duplicate,
                deletedAt = deletedAt,
                collectionRunId = collectionRunId,
                collectionOperation = collectionOperation,
                queryType = queryType,
                pageNo = 1,
                businessType = businessType,
            )
    }

    private fun createProcessingJobPort(): NaraSourcePayloadProcessingJobPort =
        Proxy.newProxyInstance(
            NaraSourcePayloadProcessingJobPort::class.java.classLoader,
            arrayOf(NaraSourcePayloadProcessingJobPort::class.java),
        ) { _, method, args ->
            when (method.name) {
                "findByRequestKeyIncludingDeleted" -> jobResult.takeIf { it.duplicate }
                "insertIfAbsent" -> {
                    insertedJobCommand = args?.single() as NaraSourcePayloadJobInsertCommand
                    jobResult
                }
                else -> error("호출을 지원하지 않는 테스트용 공통 Job 포트 메서드입니다. method=${method.name}")
            }
        } as NaraSourcePayloadProcessingJobPort

    private inner class FakeSourcePayloadIngestionPort : BidNoticeListSourcePayloadPort {
        var result: BidNoticeListSourcePayloadResult = insertResult(duplicate = false)
        var commandOrNull: BidNoticeListSourcePayloadInsertCommand? = null
        val command: BidNoticeListSourcePayloadInsertCommand
            get() = requireNotNull(commandOrNull)

        override fun insertIfAbsent(command: BidNoticeListSourcePayloadInsertCommand): BidNoticeListSourcePayloadResult {
            this.commandOrNull = command
            return result
        }

        override fun findByProcessingJobId(processingJobId: Long): BidNoticeListSourcePayloadResult? = result
    }

    private class RecordingApplicationEventPublisher : ApplicationEventPublisher {
        val events = mutableListOf<Any>()

        override fun publishEvent(event: Any) {
            events += event
        }
    }

    companion object {
        @JvmStatic
        fun validQueryTypes(): List<Arguments> =
            listOf(
                Arguments.of("""{"inqryDiv":"1"}""", NaraBidNoticeQueryType.REGISTERED_AT),
                Arguments.of("""{"inqryDiv":1}""", NaraBidNoticeQueryType.REGISTERED_AT),
                Arguments.of("""{"inqryDiv":"2"}""", NaraBidNoticeQueryType.BID_NOTICE_NO),
                Arguments.of("""{"inqryDiv":2}""", NaraBidNoticeQueryType.BID_NOTICE_NO),
                Arguments.of("""{"inqryDiv":"3"}""", NaraBidNoticeQueryType.CHANGED_AT),
                Arguments.of("""{"inqryDiv":3}""", NaraBidNoticeQueryType.CHANGED_AT),
            )

        @JvmStatic
        fun operationBusinessTypes(): List<Arguments> =
            listOf(
                Arguments.of(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, BidType.CONSTRUCTION),
                Arguments.of(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_THNG, BidType.GOODS),
                Arguments.of(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_SERVC, BidType.SERVICE),
            )

        @JvmStatic
        fun invalidQueryTypes(): List<String> =
            listOf(
                "{}",
                """{"inqryDiv":null}""",
                """{"inqryDiv":""}""",
                """{"inqryDiv":" 1 "}""",
                """{"inqryDiv":"01"}""",
                """{"inqryDiv":true}""",
                """{"inqryDiv":false}""",
                """{"inqryDiv":1.0}""",
                """{"inqryDiv":[]}""",
                """{"inqryDiv":{}}""",
                """{"inqryDiv":0}""",
                """{"inqryDiv":-1}""",
                """{"inqryDiv":4}""",
            )

        @JvmStatic
        fun invalidWindowPageNos(): List<String> =
            listOf(
                """{"inqryDiv":"1"}""",
                """{"inqryDiv":"1","pageNo":null}""",
                """{"inqryDiv":"1","pageNo":"01"}""",
                """{"inqryDiv":"1","pageNo":0}""",
                """{"inqryDiv":"1","pageNo":-1}""",
                """{"inqryDiv":"1","pageNo":1.5}""",
                """{"inqryDiv":"1","pageNo":1000000000}""",
            )

        private const val JOB_ID = 101L
        private const val REQUEST_KEY = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260618:page=1"
    }
}
