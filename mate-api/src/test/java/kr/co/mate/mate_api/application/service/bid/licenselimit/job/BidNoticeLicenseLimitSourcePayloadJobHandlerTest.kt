package kr.co.mate.mate_api.application.service.bid.licenselimit.job

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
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

class BidNoticeLicenseLimitSourcePayloadJobHandlerTest {
    private val sourcePayloadPort = mock(BidNoticeLicenseLimitSourcePayloadPort::class.java)
    private val preparationService = mock(BidNoticeLicenseLimitSourcePayloadPreparationService::class.java)
    private val finalizer = mock(BidNoticeLicenseLimitSourcePayloadJobFinalizer::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-07-15T01:00:00Z"), ZoneOffset.ofHours(9))
    private val handler = BidNoticeLicenseLimitSourcePayloadJobHandler(sourcePayloadPort, preparationService, finalizer, clock)
    private val claim = claim()

    @Test
    @DisplayName("LICENSE_LIMIT가 아닌 Job은 원문 조회 전에 영구 오류로 거부한다")
    fun prepare_wrongPayloadType_throwsPermanentException() {
        val wrongClaim = claim.copy(payloadType = NaraSourcePayloadType.PARTICIPATION_REGION)

        assertThatThrownBy { handler.prepare(wrongClaim) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        verifyNoInteractions(sourcePayloadPort, preparationService)
    }

    @Test
    @DisplayName("Job과 연결된 면허제한 원문이 없으면 영구 오류로 분류한다")
    fun prepare_missingSourcePayload_throwsPermanentException() {
        `when`(sourcePayloadPort.findByProcessingJobId(claim.jobId)).thenReturn(null)

        assertThatThrownBy { handler.prepare(claim) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("jobId=${claim.jobId}")

        verifyNoInteractions(preparationService)
    }

    @Test
    @DisplayName("Job과 원문의 requestKey가 다르면 준비하지 않고 영구 오류로 분류한다")
    fun prepare_mismatchedSourcePayload_throwsPermanentException() {
        `when`(sourcePayloadPort.findByProcessingJobId(claim.jobId)).thenReturn(savedPayload(requestKey = "other-key"))

        assertThatThrownBy { handler.prepare(claim) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        verifyNoInteractions(preparationService)
    }

    @Test
    @DisplayName("일치하는 Job과 원문은 고정 시각과 함께 preparation service로 넘긴다")
    fun prepare_matchingSourcePayload_delegatesPreparation() {
        val saved = savedPayload()
        val expected = batchFailure()
        val preparedAt = OffsetDateTime.now(clock)
        `when`(sourcePayloadPort.findByProcessingJobId(claim.jobId)).thenReturn(saved)
        `when`(preparationService.prepare(saved, preparedAt)).thenReturn(expected)

        assertThat(handler.prepare(claim)).isSameAs(expected)

        verify(preparationService).prepare(saved, preparedAt)
    }

    @Test
    @DisplayName("다른 종류의 준비 결과가 들어오면 영구 오류로 분류한다")
    fun finalize_wrongPreparedResult_throwsPermanentException() {
        assertThatThrownBy { handler.finalize(claim, OtherPreparedResult) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        verifyNoInteractions(finalizer)
    }

    @Test
    @DisplayName("면허제한 준비 결과는 token finalizer로 넘기고 확정 결과를 반환한다")
    fun finalize_licenseLimitPreparedResult_delegatesFinalizer() {
        val prepared = batchFailure()
        `when`(finalizer.finalize(claim, prepared)).thenReturn(true)

        assertThat(handler.finalize(claim, prepared)).isTrue()

        verify(finalizer).finalize(claim, prepared)
    }

    @Test
    @DisplayName("면허제한 handler와 준비 결과는 LICENSE_LIMIT 유형을 제공한다")
    fun payloadType_isLicenseLimit() {
        val result = batchFailure()

        assertThat(handler.payloadType).isEqualTo(NaraSourcePayloadType.LICENSE_LIMIT)
        assertThat(result.payloadType).isEqualTo(NaraSourcePayloadType.LICENSE_LIMIT)
    }

    private fun batchFailure() =
        BidNoticeLicenseLimitSourcePayloadPreparedResult.BatchFailure(
            itemCount = 1,
            errorMessage = "failure",
            processedAt = OffsetDateTime.parse("2026-07-15T10:00:00+09:00"),
        )

    private fun savedPayload(requestKey: String = claim.requestKey): BidNoticeLicenseLimitSourcePayloadResult =
        BidNoticeLicenseLimitSourcePayloadResult(
            id = 11L,
            processingJobId = claim.jobId,
            requestKey = requestKey,
            bidNtceNo = "20260700001",
            bidNtceOrd = "00",
            requestParams = JsonMapper.builder().build().readTree("{}"),
            payloadJson = JsonMapper.builder().build().readTree("{}"),
            fetchedAt = OffsetDateTime.parse("2026-07-15T10:00:00+09:00"),
            requestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE,
            itemCount = 0,
        )

    private fun claim() =
        NaraSourcePayloadJobClaimResult(
            jobId = 101L,
            payloadType = NaraSourcePayloadType.LICENSE_LIMIT,
            requestKey = "request-key",
            processingToken = UUID.randomUUID(),
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = OffsetDateTime.parse("2026-07-15T10:00:00+09:00"),
            itemCount = 0,
            collectionRunId = null,
            collectionOperation = null,
            pageNo = null,
        )

    private data object OtherPreparedResult : NaraSourcePayloadJobPreparedResult {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.PARTICIPATION_REGION
    }
}
