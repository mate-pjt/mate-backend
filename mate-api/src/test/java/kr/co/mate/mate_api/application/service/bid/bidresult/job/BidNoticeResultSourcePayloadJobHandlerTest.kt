package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFinalizationContextPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultSourcePayloadRecord
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultBatchFailure
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultParseErrorCode
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BidNoticeResultSourcePayloadJobHandlerTest {
    private val sourcePort = mock(BidNoticeResultSourcePayloadPort::class.java)
    private val contextPort = mock(BidNoticeResultFinalizationContextPort::class.java)
    private val preparationService = mock(BidNoticeResultPagePreparationService::class.java)
    private val finalizer = mock(BidNoticeResultSourcePayloadJobFinalizer::class.java)
    private val handler =
        BidNoticeResultSourcePayloadJobHandler(
            sourcePort,
            contextPort,
            preparationService,
            finalizer,
            Clock.fixed(Instant.parse("2026-08-12T00:00:00Z"), ZoneOffset.UTC),
        )
    private val json = JsonMapper.builder().build()

    @Test
    @DisplayName("Job과 연결된 원문이 없으면 영구 실패한다")
    fun prepare_missingSourcePayload_throwsPermanentException() {
        val exception = assertThrows<NaraSourcePayloadJobPermanentException> { handler.prepare(claim()) }

        assertThat(exception.message).contains("연결된 원문")
    }

    @Test
    @DisplayName("BID_RESULT handler에 다른 종류의 준비 결과가 들어오면 영구 실패한다")
    fun finalize_otherPreparedResult_throwsPermanentException() {
        val other =
            object : NaraSourcePayloadJobPreparedResult {
                override val payloadType = NaraSourcePayloadType.BID_NOTICE_LIST
            }

        val exception = assertThrows<NaraSourcePayloadJobPermanentException> { handler.finalize(claim(), other) }

        assertThat(exception.message).contains("다른 준비 결과")
    }

    @Test
    fun `정상 WINDOW 원문은 요청 행 수를 전달하고 고정 clock 시각의 준비 결과를 만든다`() {
        val source = source(itemCount = 0)
        val page = page(succeeded = 0)
        `when`(sourcePort.findByProcessingJobId(1)).thenReturn(source)
        `when`(preparationService.prepare(context(source), source.payloadJson)).thenReturn(page)

        val result = handler.prepare(claim(itemCount = 0)) as BidNoticeResultSourcePayloadPreparedResult

        assertThat(result.sourcePayloadId).isEqualTo(source.id)
        assertThat(result.page).isSameAs(page)
        assertThat(result.processedAt).isEqualTo(OffsetDateTime.parse("2026-08-12T00:00:00Z"))
        verify(preparationService).prepare(context(source), source.payloadJson)
        verifyNoInteractions(contextPort)
    }

    @Test
    fun `Job과 원문의 식별 정보가 다르면 준비 서비스를 호출하지 않고 영구 실패한다`() {
        `when`(sourcePort.findByProcessingJobId(1)).thenReturn(source(requestKey = "other"))

        val exception = assertThrows<NaraSourcePayloadJobPermanentException> { handler.prepare(claim()) }

        assertThat(exception.message).contains("연결 정보")
        verifyNoInteractions(preparationService, contextPort)
    }

    @Test
    fun `요청 행 수가 양의 정수가 아니면 영구 실패한다`() {
        val source = source(requestParams = json.readTree("""{"numOfRows":"0"}"""))
        `when`(sourcePort.findByProcessingJobId(1)).thenReturn(source)

        val exception = assertThrows<NaraSourcePayloadJobPermanentException> { handler.prepare(claim()) }

        assertThat(exception.message).contains("양의 정수")
        verifyNoInteractions(preparationService)
    }

    @Test
    fun `envelope 전체 실패와 원문 처리 건수 불일치는 각각 영구 실패한다`() {
        val source = source()
        `when`(sourcePort.findByProcessingJobId(1)).thenReturn(source)
        `when`(preparationService.prepare(context(source), source.payloadJson)).thenReturn(
            BidNoticeResultPagePreparationResult.BatchFailure(
                source.id,
                source.sourceOperation,
                NaraBidResultBatchFailure(NaraBidResultParseErrorCode.INVALID_ENVELOPE, "body", "invalid"),
            ),
        )
        assertThat(assertThrows<NaraSourcePayloadJobPermanentException> { handler.prepare(claim()) }.message)
            .contains("envelope")

        `when`(preparationService.prepare(context(source), source.payloadJson)).thenReturn(page(succeeded = 9))
        assertThat(assertThrows<NaraSourcePayloadJobPermanentException> { handler.prepare(claim()) }.message)
            .contains("준비 건수")
    }

    private fun source(
        requestKey: String = "request-key",
        itemCount: Int = 10,
        requestParams: tools.jackson.databind.JsonNode = json.readTree("""{"numOfRows":100}"""),
    ) = BidNoticeResultSourcePayloadRecord(
        99,
        1,
        requestKey,
        BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK,
        BidNoticeResultRequestScope.WINDOW,
        BidType.CONSTRUCTION,
        requestParams,
        json.readTree("""{"response":{}}"""),
        OffsetDateTime.parse("2026-08-11T23:00:00Z"),
        1,
        1,
        null,
        null,
        itemCount,
    )

    private fun context(source: BidNoticeResultSourcePayloadRecord) =
        BidNoticeResultPagePreparationContext(
            source.id,
            source.sourceOperation,
            source.businessType,
            source.requestScope,
            source.pageNo,
            100,
            source.fetchedAt,
        )

    private fun page(succeeded: Int) =
        BidNoticeResultPagePreparationResult.Page(
            99,
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK,
            null,
            BidNoticeResultPreparedPageObservation(
                NaraBidResultEnvelopeStatus.HAS_ROWS,
                1,
                100,
                succeeded,
                succeeded,
                0,
                0,
            ),
            BidNoticeResultPreparedItems.OpeningSummaries(emptyList()),
            emptyList(),
        )

    private fun claim(itemCount: Int = 10) =
        NaraSourcePayloadJobClaimResult(
            jobId = 1,
            payloadType = NaraSourcePayloadType.BID_RESULT,
            requestKey = "request-key",
            processingToken = UUID.fromString("00000000-0000-0000-0000-000000000001"),
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = OffsetDateTime.parse("2026-08-12T00:00:00Z"),
            itemCount = itemCount,
            collectionRunId = 1,
            collectionOperation = NaraCollectionRunOperation.BID_RESULT,
            pageNo = 1,
        )
}
