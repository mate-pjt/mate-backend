package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFinalizationContextPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadIngestionPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultLogicalPageQuery
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultLockedTarget
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultSourcePayloadRecord
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.bidresult.event.BidNoticeResultSourcePayloadReceivedPayload
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemContainerReader
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraSourcePayloadErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.context.ApplicationEventPublisher
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class BidNoticeResultSourcePayloadIngestionServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val operationPort = mock(NaraCollectionRunOperationAcceptancePort::class.java)
    private val contextPort = mock(BidNoticeResultFinalizationContextPort::class.java)
    private val ingestionPort = mock(BidNoticeResultSourcePayloadIngestionPort::class.java)
    private val sourcePort = mock(BidNoticeResultSourcePayloadPort::class.java)
    private val jobPort = mock(NaraSourcePayloadProcessingJobPort::class.java)
    private val events = mutableListOf<Any>()
    private val publisher = ApplicationEventPublisher { event -> events += event }
    private val service =
        BidNoticeResultSourcePayloadIngestionService(
            operationPort,
            contextPort,
            ingestionPort,
            sourcePort,
            jobPort,
            BidNoticeResultSourcePayloadIngestionValidator(),
            BidNoticeResultRawItemCounter(NaraBidResultItemContainerReader()),
            publisher,
            Clock.fixed(Instant.parse("2026-08-12T00:00:00Z"), ZoneOffset.UTC),
            kr.co.mate.mate_api.application.service.bid.collectionrange
                .ingestionOnlyFence(),
        )

    @BeforeEach
    fun setUp() {
        events.clear()
        `when`(operationPort.lockForPayloadIngestion(1, NaraCollectionRunOperation.BID_RESULT))
            .thenReturn(NaraCollectionRunOperationStatus.PENDING)
        `when`(contextPort.findTargetForUpdate(10)).thenReturn(target())
    }

    @Test
    @DisplayName("공식 배열의 신규 direct page는 실제 item 수로 Job·원문과 target 수신을 확정한다")
    fun ingest_newDirectPage_savesJobPayloadAndTargetProgress() {
        `when`(jobPort.insertIfAbsent(expectedJobCommand())).thenReturn(job())
        `when`(ingestionPort.establishExpectedPageCount(10, 1, ACCEPTED_AT)).thenReturn(true)
        `when`(ingestionPort.insert(expectedSourceInsertCommand())).thenReturn(source())

        val result = service.ingest(command())

        assertThat(result.processingJobId).isEqualTo(20)
        assertThat(result.receivedItemCount).isEqualTo(2)
        assertThat(result.duplicate).isFalse()
        verify(ingestionPort).establishExpectedPageCount(10, 1, ACCEPTED_AT)
        verify(ingestionPort).markSourceReceivedIfComplete(10, 1, ACCEPTED_AT)
        val event = events.single() as MateEvent<*>
        assertThat((event.payload as BidNoticeResultSourcePayloadReceivedPayload).jobId).isEqualTo(20)
    }

    @Test
    @DisplayName("malformed item container도 원문은 그대로 저장하고 파생 item count만 0으로 기록한다")
    fun ingest_malformedItemContainer_preservesRawPayloadWithZeroCount() {
        val malformedPayload = jsonMapper.readTree("""{"response":{"body":{"items":7}}}""")
        val command = command().copy(payloadJson = malformedPayload)
        val expectedJob = expectedJobCommand().copy(itemCount = 0)
        val expectedSource = expectedSourceInsertCommand().copy(payloadJson = malformedPayload, itemCount = 0)
        `when`(jobPort.insertIfAbsent(expectedJob)).thenReturn(job().copy(itemCount = 0))
        `when`(ingestionPort.establishExpectedPageCount(10, 1, ACCEPTED_AT)).thenReturn(true)
        `when`(ingestionPort.insert(expectedSource)).thenReturn(source().copy(payloadJson = malformedPayload, itemCount = 0))

        val result = service.ingest(command)

        assertThat(result.receivedItemCount).isZero()
        verify(jobPort).insertIfAbsent(expectedJob)
        verify(ingestionPort).insert(expectedSource)
        assertThat(expectedSource.itemCount).isZero()
        assertThat(expectedSource.payloadJson).isSameAs(malformedPayload)
    }

    @Test
    @DisplayName("동일 requestKey와 동일 identity의 기존 Job은 저장과 이벤트 없이 멱등 응답한다")
    fun ingest_existingSameIdentity_returnsDuplicateWithoutWrites() {
        `when`(jobPort.findByRequestKeyIncludingDeleted(REQUEST_KEY)).thenReturn(job(duplicate = true))
        `when`(sourcePort.findByProcessingJobId(20)).thenReturn(source())
        val replacementPayload =
            jsonMapper.readTree(
                """{"response":{"body":{"items":[{"id":1},{"id":2},{"id":3}]}}}""",
            )

        val result = service.ingest(command().copy(payloadJson = replacementPayload))

        assertThat(result.duplicate).isTrue()
        assertThat(result.receivedItemCount).isEqualTo(2)
        verify(jobPort, never()).insertIfAbsent(expectedJobCommand())
        verify(ingestionPort, never()).insert(expectedSourceInsertCommand())
        assertThat(events).isEmpty()
    }

    @Test
    @DisplayName("삭제된 requestKey는 재사용하지 못한다")
    fun ingest_deletedRequestKey_throwsDeletedReuseError() {
        `when`(jobPort.findByRequestKeyIncludingDeleted(REQUEST_KEY)).thenReturn(
            job(duplicate = true, deletedAt = OffsetDateTime.parse("2026-08-11T00:00:00Z")),
        )

        val exception = assertThrows<MateException> { service.ingest(command()) }

        assertThat(exception.errorCode).isEqualTo(NaraSourcePayloadErrorCode.DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED)
    }

    @Test
    @DisplayName("같은 논리 page가 다른 requestKey로 이미 존재하면 C006이다")
    fun ingest_existingLogicalPageWithOtherKey_throwsInternalServerError() {
        `when`(ingestionPort.findLogicalPageIncludingDeleted(logicalPageQuery())).thenReturn(
            source().copy(requestKey = "other-key"),
        )

        val exception = assertThrows<MateException> { service.ingest(command()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    @DisplayName("terminal operation에는 신규 원문을 접수하지 않는다")
    fun ingest_completedOperation_throwsInvalidInput() {
        `when`(operationPort.lockForPayloadIngestion(1, NaraCollectionRunOperation.BID_RESULT))
            .thenReturn(NaraCollectionRunOperationStatus.COMPLETED)

        val exception = assertThrows<MateException> { service.ingest(command()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
    }

    @Test
    @DisplayName("direct page 2가 page 1보다 먼저 오면 C007이다")
    fun ingest_directSecondPageBeforeFirst_throwsResourceConflict() {
        `when`(contextPort.findTargetForUpdate(10)).thenReturn(target(expectedPayloadCount = null))
        val command = command(pageNo = 2, targetPageCount = 2)

        val exception = assertThrows<MateException> { service.ingest(command) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
    }

    @Test
    @DisplayName("기존 requestKey의 원문 identity가 달라지면 C006이다")
    fun ingest_existingRequestKeyWithChangedParams_throwsInternalServerError() {
        `when`(jobPort.findByRequestKeyIncludingDeleted(REQUEST_KEY)).thenReturn(job(duplicate = true))
        `when`(sourcePort.findByProcessingJobId(20)).thenReturn(source().copy(targetPageCount = 2))

        val exception = assertThrows<MateException> { service.ingest(command()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    private fun command(
        pageNo: Int = 1,
        targetPageCount: Int = 1,
    ): BidNoticeResultSourcePayloadIngestCommand {
        val params =
            jsonMapper.readTree(
                """{"pageNo":$pageNo,"numOfRows":100,"type":"json","inqryDiv":"2","bidNtceNo":"R26BK00000001"}""",
            )
        return BidNoticeResultSourcePayloadIngestCommand(
            "NARA",
            OPERATION,
            BidNoticeResultRequestScope.BID_NOTICE,
            BidType.CONSTRUCTION,
            BidNoticeResultRequestKey.page(DIRECT_KEY, pageNo),
            params,
            jsonMapper.readTree(
                """{"response":{"body":{"items":[{"bidNtceNo":"R26BK00000001"},{"bidNtceNo":"R26BK00000002"}]}}}""",
            ),
            OffsetDateTime.parse("2026-08-12T00:00:00Z"),
            1,
            NaraCollectionRunOperation.BID_RESULT,
            pageNo,
            10,
            targetPageCount,
        )
    }

    private fun target(expectedPayloadCount: Int? = null) =
        BidNoticeResultLockedTarget(
            10,
            1,
            BidNoticeResultTargetStage.DETAIL,
            OPERATION,
            5,
            "R26BK00000001",
            "000",
            null,
            null,
            null,
            BidType.CONSTRUCTION,
            DIRECT_KEY,
            expectedPayloadCount,
            "PENDING",
        )

    private fun job(
        duplicate: Boolean = false,
        deletedAt: OffsetDateTime? = null,
    ) = NaraSourcePayloadJobInsertResult(
        20,
        NaraSourcePayloadType.BID_RESULT,
        REQUEST_KEY,
        NaraSourcePayloadJobStatus.RECEIVED,
        2,
        0,
        0,
        0,
        duplicate,
        deletedAt,
        1,
        NaraCollectionRunOperation.BID_RESULT,
        null,
        1,
        null,
    )

    private fun source() =
        BidNoticeResultSourcePayloadRecord(
            30,
            20,
            REQUEST_KEY,
            OPERATION,
            BidNoticeResultRequestScope.BID_NOTICE,
            BidType.CONSTRUCTION,
            command().requestParams,
            command().payloadJson,
            OffsetDateTime.parse("2026-08-12T00:00:00Z"),
            1,
            1,
            10,
            1,
            2,
        )

    private fun expectedJobCommand() =
        NaraSourcePayloadJobInsertCommand(
            NaraSourcePayloadType.BID_RESULT,
            REQUEST_KEY,
            1,
            NaraCollectionRunOperation.BID_RESULT,
            null,
            1,
            2,
            ACCEPTED_AT,
            null,
        )

    private fun expectedSourceInsertCommand(): BidNoticeResultSourcePayloadInsertCommand {
        val command = command()
        return BidNoticeResultSourcePayloadInsertCommand(
            20,
            REQUEST_KEY,
            OPERATION,
            BidNoticeResultRequestScope.BID_NOTICE,
            BidType.CONSTRUCTION,
            command.requestParams,
            command.payloadJson,
            command.fetchedAt,
            1,
            1,
            10,
            1,
            2,
            ACCEPTED_AT,
        )
    }

    private fun logicalPageQuery() =
        BidNoticeResultLogicalPageQuery(
            1,
            OPERATION,
            BidType.CONSTRUCTION,
            BidNoticeResultRequestScope.BID_NOTICE,
            1,
            10,
        )

    private companion object {
        val OPERATION = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL
        const val DIRECT_KEY = "BID_RESULT_DETAIL:1:RESERVE:notice=5"
        const val REQUEST_KEY = "$DIRECT_KEY:page=1"
        val ACCEPTED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
    }
}
