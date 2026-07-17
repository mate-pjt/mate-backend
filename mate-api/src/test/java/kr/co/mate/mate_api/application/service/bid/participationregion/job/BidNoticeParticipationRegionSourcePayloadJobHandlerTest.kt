package kr.co.mate.mate_api.application.service.bid.participationregion.job

import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BidNoticeParticipationRegionSourcePayloadJobHandlerTest {
    private val sourcePayloadPort = mock(BidNoticeParticipationRegionSourcePayloadPort::class.java)
    private val preparationService = mock(BidNoticeParticipationRegionSourcePayloadPreparationService::class.java)
    private val finalizer = mock(BidNoticeParticipationRegionSourcePayloadJobFinalizer::class.java)
    private val handler =
        BidNoticeParticipationRegionSourcePayloadJobHandler(
            sourcePayloadPort,
            preparationService,
            finalizer,
            Clock.fixed(Instant.parse("2026-07-13T01:00:00Z"), ZoneOffset.ofHours(9)),
        )
    private val claim = claim()

    @Test
    @DisplayName("연결된 원문 저장 데이터를 찾으면 고정된 시각으로 준비 서비스에 전달한다")
    fun prepare_existingPayload_delegatesWithClockTime() {
        val saved = mock(BidNoticeParticipationRegionSourcePayloadResult::class.java)
        val prepared = preparedResult()
        `when`(sourcePayloadPort.findByProcessingJobId(claim.jobId)).thenReturn(saved)
        `when`(preparationService.prepare(saved, OffsetDateTime.parse("2026-07-13T10:00:00+09:00"))).thenReturn(prepared)

        val result = handler.prepare(claim)

        assertThat(result).isSameAs(prepared)
        verify(preparationService).prepare(saved, OffsetDateTime.parse("2026-07-13T10:00:00+09:00"))
    }

    @Test
    @DisplayName("연결된 원문 저장 데이터가 없으면 영구 실패로 분류한다")
    fun prepare_missingPayload_throwsPermanentFailure() {
        `when`(sourcePayloadPort.findByProcessingJobId(claim.jobId)).thenReturn(null)

        assertThatThrownBy { handler.prepare(claim) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
    }

    @Test
    @DisplayName("참가가능지역 준비 결과만 확정기에 전달한다")
    fun finalize_participationRegionResult_delegatesToFinalizer() {
        val prepared = preparedResult()
        `when`(finalizer.finalize(claim, prepared)).thenReturn(true)

        assertThat(handler.finalize(claim, prepared)).isTrue()
        verify(finalizer).finalize(claim, prepared)
    }

    @Test
    @DisplayName("다른 종류의 준비 결과는 영구 실패로 거부한다")
    fun finalize_otherPayloadType_throwsPermanentFailure() {
        val other =
            object : NaraSourcePayloadJobPreparedResult {
                override val payloadType = NaraSourcePayloadType.PARTICIPATION_REGION
            }

        assertThatThrownBy { handler.finalize(claim, other) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
    }

    @Test
    @DisplayName("참가가능지역 준비 결과의 공통 payloadType 계약은 항상 참가가능지역이다")
    fun preparedResults_exposeParticipationRegionPayloadType() {
        assertThat(preparedResult().payloadType).isEqualTo(NaraSourcePayloadType.PARTICIPATION_REGION)
        val normalized = BidNoticeParticipationRegionSourcePayloadPreparedResult.Normalize(command = mock())
        assertThat(normalized.payloadType).isEqualTo(NaraSourcePayloadType.PARTICIPATION_REGION)
    }

    private fun preparedResult(): BidNoticeParticipationRegionSourcePayloadPreparedResult =
        BidNoticeParticipationRegionSourcePayloadPreparedResult.BatchFailure(
            itemCount = 1,
            errorMessage = "invalid envelope",
            processedAt = OffsetDateTime.parse("2026-07-13T10:00:01+09:00"),
        )

    private fun claim() =
        NaraSourcePayloadJobClaimResult(
            jobId = 10L,
            payloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
            requestKey = "request-key",
            processingToken = UUID.randomUUID(),
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = OffsetDateTime.parse("2026-07-13T10:00:00+09:00"),
            itemCount = 1,
            collectionRunId = null,
            collectionOperation = null,
            pageNo = null,
        )
}
