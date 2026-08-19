package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

class BidNoticeBaseAmountSourcePayloadJobHandlerTest {
    private val sourcePayloadPort = mock(BidNoticeBaseAmountSourcePayloadPort::class.java)
    private val preparationService = mock(BidNoticeBaseAmountSourcePayloadPreparationService::class.java)
    private val finalizer = mock(BidNoticeBaseAmountSourcePayloadJobFinalizer::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-07-25T01:30:00Z"), ZoneId.of("Asia/Seoul"))
    private val handler =
        BidNoticeBaseAmountSourcePayloadJobHandler(
            sourcePayloadPort,
            preparationService,
            finalizer,
            clock,
        )

    @DisplayName("BASE_AMOUNT Job은 연결된 원문을 고정 시각으로 준비 서비스에 전달한다")
    @Test
    fun prepare_matchingBaseAmountJob_delegatesWithClockTime() {
        val claim = claim()
        val saved = savedResult()
        val prepared = batchFailure()
        `when`(sourcePayloadPort.findByProcessingJobId(claim.jobId)).thenReturn(saved)
        `when`(preparationService.prepare(saved, PREPARED_AT)).thenReturn(prepared)

        val result = handler.prepare(claim)

        assertThat(result).isSameAs(prepared)
        verify(preparationService).prepare(saved, PREPARED_AT)
    }

    @DisplayName("다른 payload 유형의 Job은 원문을 조회하지 않고 영구 실패한다")
    @Test
    fun prepare_otherPayloadType_throwsPermanentFailureBeforeLookup() {
        val claim = claim().copy(payloadType = NaraSourcePayloadType.BID_NOTICE_LIST)

        assertThatThrownBy { handler.prepare(claim) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        verify(sourcePayloadPort, never()).findByProcessingJobId(claim.jobId)
    }

    @DisplayName("Job과 연결된 원문이 없으면 영구 실패한다")
    @Test
    fun prepare_missingPayload_throwsPermanentFailure() {
        val claim = claim()
        `when`(sourcePayloadPort.findByProcessingJobId(claim.jobId)).thenReturn(null)

        assertThatThrownBy { handler.prepare(claim) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        verify(preparationService, never()).prepare(savedResult(), PREPARED_AT)
    }

    @DisplayName("Job과 원문의 식별 정보가 하나라도 다르면 준비하지 않고 영구 실패한다")
    @Test
    fun prepare_mismatchedPayloadIdentity_throwsPermanentFailure() {
        val claim = claim()
        val base = savedResult()
        val mismatches =
            listOf(
                base.copy(processingJobId = claim.jobId + 1),
                base.copy(requestKey = "other-key"),
                base.copy(collectionRunId = requireNotNull(claim.collectionRunId) + 1),
                base.copy(collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT),
            )

        mismatches.forEach { saved ->
            `when`(sourcePayloadPort.findByProcessingJobId(claim.jobId)).thenReturn(saved)
            assertThatThrownBy { handler.prepare(claim) }
                .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
        }

        verify(preparationService, never()).prepare(base, PREPARED_AT)
    }

    @DisplayName("기초금액 준비 결과만 finalizer에 전달한다")
    @Test
    fun finalize_baseAmountPreparedResult_delegatesToFinalizer() {
        val claim = claim()
        val prepared = batchFailure()
        `when`(finalizer.finalize(claim, prepared)).thenReturn(true)

        assertThat(handler.finalize(claim, prepared)).isTrue()
        verify(finalizer).finalize(claim, prepared)
    }

    @DisplayName("다른 종류의 준비 결과가 들어오면 영구 실패한다")
    @Test
    fun finalize_otherPreparedResult_throwsPermanentFailure() {
        val other =
            object : NaraSourcePayloadJobPreparedResult {
                override val payloadType = NaraSourcePayloadType.BASE_AMOUNT
            }

        assertThatThrownBy { handler.finalize(claim(), other) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
    }

    @DisplayName("Normalize와 BatchFailure 준비 결과는 모두 BASE_AMOUNT 유형을 반환한다")
    @Test
    fun preparedResults_exposeBaseAmountPayloadType() {
        val normalize =
            BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize(
                businessType = BidType.CONSTRUCTION,
                command = mock(),
            )
        val results: List<BidNoticeBaseAmountSourcePayloadPreparedResult> = listOf(normalize, batchFailure())

        assertThat(results.map { it.payloadType })
            .containsOnly(NaraSourcePayloadType.BASE_AMOUNT)
    }

    private fun claim(): NaraSourcePayloadJobClaimResult =
        NaraSourcePayloadJobClaimResult(
            jobId = JOB_ID,
            payloadType = NaraSourcePayloadType.BASE_AMOUNT,
            requestKey = REQUEST_KEY,
            processingToken = UUID.fromString("eb655ee9-08ab-4c08-b9ee-612c4a2dcbb7"),
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = PREPARED_AT.minusSeconds(1),
            itemCount = 0,
            collectionRunId = COLLECTION_RUN_ID,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            pageNo = 1,
        )

    private fun savedResult(): BidNoticeBaseAmountSourcePayloadResult =
        BidNoticeBaseAmountSourcePayloadResult(
            id = 12L,
            processingJobId = JOB_ID,
            collectionRunId = COLLECTION_RUN_ID,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
            requestKey = REQUEST_KEY,
            requestParams = JsonMapper.builder().build().readTree("""{"pageNo":1}"""),
            targetBidNoticeId = null,
            requestedBidNtceNo = null,
            requestedBidNtceOrd = null,
            itemCount = 0,
            payloadJson = JsonMapper.builder().build().readTree("{}"),
            fetchedAt = PREPARED_AT.minusMinutes(1),
        )

    private fun batchFailure(): BidNoticeBaseAmountSourcePayloadPreparedResult.BatchFailure =
        BidNoticeBaseAmountSourcePayloadPreparedResult.BatchFailure(
            businessType = BidType.CONSTRUCTION,
            itemCount = 0,
            errorMessage = "invalid envelope",
            processedAt = PREPARED_AT,
        )

    private companion object {
        private const val JOB_ID = 11L
        private const val COLLECTION_RUN_ID = 700L
        private const val REQUEST_KEY = "base-amount:window:202607251020:1"
        private val PREPARED_AT = OffsetDateTime.parse("2026-07-25T10:30:00+09:00")
    }
}
