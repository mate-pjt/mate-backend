package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticeListSourcePayloadJobHandlerTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val sourcePayloadPort = mock(BidNoticeListSourcePayloadPort::class.java)
    private val preparationService = mock(BidNoticeListSourcePayloadPreparationService::class.java)
    private val finalizer = mock(BidNoticeListSourcePayloadJobFinalizer::class.java)
    private val handler = BidNoticeListSourcePayloadJobHandler(sourcePayloadPort, preparationService, finalizer)
    private val claim = claim()

    @Test
    @DisplayName("Job과 연결된 원문이 없으면 영구 처리 실패로 분류한다")
    fun prepare_missingSourcePayload_throwsPermanentException() {
        `when`(sourcePayloadPort.findByProcessingJobId(claim.jobId)).thenReturn(null)

        assertThatThrownBy { handler.prepare(claim) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("jobId=${claim.jobId}")

        verifyNoInteractions(preparationService)
    }

    @Test
    @DisplayName("유효한 Job과 원문은 Job 업무 유형을 준비 서비스에 전달한다")
    fun prepare_validBusinessType_passesJobBusinessTypeToPreparation() {
        val goodsClaim = claim(businessType = BidType.GOODS)
        val sourcePayload = sourcePayload(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_THNG.name)
        val prepared = preparedResult()
        `when`(sourcePayloadPort.findByProcessingJobId(goodsClaim.jobId)).thenReturn(sourcePayload)
        `when`(preparationService.prepare(sourcePayload, BidType.GOODS)).thenReturn(prepared)

        val result = handler.prepare(goodsClaim)

        assertThat(result).isSameAs(prepared)
        verify(preparationService).prepare(sourcePayload, BidType.GOODS)
    }

    @Test
    @DisplayName("공고 목록 Job의 업무 유형이 없으면 영구 처리 실패로 분류한다")
    fun prepare_missingJobBusinessType_throwsPermanentException() {
        val claimWithoutBusinessType = claim(businessType = null)
        `when`(sourcePayloadPort.findByProcessingJobId(claimWithoutBusinessType.jobId))
            .thenReturn(sourcePayload(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK.name))

        assertThatThrownBy { handler.prepare(claimWithoutBusinessType) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("업무 유형이 없습니다")

        verifyNoInteractions(preparationService)
    }

    @ParameterizedTest
    @MethodSource("invalidSourceOperations")
    @DisplayName("원문의 source operation이 없거나 알 수 없는 값이면 영구 처리 실패로 분류한다")
    fun prepare_invalidSourceOperation_throwsPermanentException(sourceOperation: String?) {
        `when`(sourcePayloadPort.findByProcessingJobId(claim.jobId)).thenReturn(sourcePayload(sourceOperation))

        assertThatThrownBy { handler.prepare(claim) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("source operation")

        verifyNoInteractions(preparationService)
    }

    @Test
    @DisplayName("Job 업무 유형과 원문 operation의 업무 유형이 다르면 영구 처리 실패로 분류한다")
    fun prepare_mismatchedBusinessType_throwsPermanentException() {
        `when`(sourcePayloadPort.findByProcessingJobId(claim.jobId))
            .thenReturn(sourcePayload(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_SERVC.name))

        assertThatThrownBy { handler.prepare(claim) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("일치하지 않습니다")

        verifyNoInteractions(preparationService)
    }

    @Test
    @DisplayName("다른 종류의 준비 결과가 들어오면 영구 처리 실패로 분류한다")
    fun finalize_wrongPreparedResult_throwsPermanentException() {
        assertThatThrownBy { handler.finalize(claim, OtherPreparedResult) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("PARTICIPATION_REGION")

        verifyNoInteractions(finalizer)
    }

    @Test
    @DisplayName("공고 목록 준비 결과는 BID_NOTICE_LIST payload type을 반환한다")
    fun preparedResult_payloadType_isBidNoticeList() {
        val result =
            BidNoticeListSourcePayloadPreparedResult.Page(
                sourcePayloadId = 11L,
                itemCount = 0,
                processedAt = OffsetDateTime.parse("2026-07-15T09:00:00+09:00"),
                collectionRunId = null,
                collectionOperation = null,
                parseResult = NaraBidNoticeListParseResult(emptyList(), emptyList()),
                upsertCommands = emptyList(),
            )

        assertThat(result.payloadType).isEqualTo(NaraSourcePayloadType.BID_NOTICE_LIST)
        assertThat(handler.payloadType).isEqualTo(NaraSourcePayloadType.BID_NOTICE_LIST)
    }

    private fun claim(businessType: BidType? = BidType.CONSTRUCTION) =
        NaraSourcePayloadJobClaimResult(
            jobId = 10L,
            payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
            requestKey = "request-key",
            processingToken = UUID.randomUUID(),
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = OffsetDateTime.parse("2026-07-15T09:00:00+09:00"),
            itemCount = 0,
            collectionRunId = null,
            collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            pageNo = 1,
            businessType = businessType,
        )

    private fun sourcePayload(sourceOperation: String?) =
        BidNoticeListSourcePayloadResult(
            id = 11L,
            processingJobId = claim.jobId,
            requestKey = claim.requestKey,
            payloadJson = jsonMapper.readTree("{}"),
            itemCount = 0,
            collectionRunId = null,
            collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            duplicate = false,
            source = "NARA",
            sourceOperation = sourceOperation,
            collectionMode = SourceCollectionMode.INCREMENTAL.name,
            requestParams = jsonMapper.readTree("{}"),
        )

    private fun preparedResult() =
        BidNoticeListSourcePayloadPreparedResult.Page(
            sourcePayloadId = 11L,
            itemCount = 0,
            processedAt = OffsetDateTime.parse("2026-07-15T09:00:00+09:00"),
            collectionRunId = null,
            collectionOperation = null,
            parseResult = NaraBidNoticeListParseResult(emptyList(), emptyList()),
            upsertCommands = emptyList(),
        )

    private object OtherPreparedResult : NaraSourcePayloadJobPreparedResult {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.PARTICIPATION_REGION
    }

    companion object {
        @JvmStatic
        fun invalidSourceOperations(): List<Arguments> =
            listOf(
                Arguments.of(null as String?),
                Arguments.of("UNKNOWN_OPERATION"),
            )
    }
}
