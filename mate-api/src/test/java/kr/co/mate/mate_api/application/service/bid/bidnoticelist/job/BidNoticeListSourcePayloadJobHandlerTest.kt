package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticeListSourcePayloadJobHandlerTest {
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

    private fun claim() =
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
        )

    private object OtherPreparedResult : NaraSourcePayloadJobPreparedResult {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.PARTICIPATION_REGION
    }
}
