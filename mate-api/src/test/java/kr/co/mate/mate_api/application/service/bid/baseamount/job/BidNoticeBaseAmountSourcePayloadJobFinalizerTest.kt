package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountNormalizeResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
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
import java.lang.reflect.Proxy
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticeBaseAmountSourcePayloadJobFinalizerTest {
    private val sourcePayloadPort = mock(BidNoticeBaseAmountSourcePayloadPort::class.java)
    private val processingJobStub = RecordingProcessingJobPort()
    private val finalizer = BidNoticeBaseAmountSourcePayloadJobFinalizer(sourcePayloadPort, processingJobStub.port)

    @DisplayName("현재 token이 아닌 worker는 정규화와 Job 완료를 모두 수행하지 않는다")
    @Test
    fun finalize_staleToken_skipsAllWrites() {
        val claim = claim()
        val prepared = normalizePrepared()
        processingJobStub.claimForUpdate = null

        assertThat(finalizer.finalize(claim, prepared)).isFalse()

        verify(sourcePayloadPort, never()).normalize(prepared.command)
        assertThat(processingJobStub.completedCommand).isNull()
    }

    @DisplayName("응답 전체 실패는 정규화 없이 모든 item을 실패로 Job에 기록한다")
    @Test
    fun finalize_batchFailure_completesFailedJobWithoutNormalize() {
        val claim = claim(itemCount = 3)
        val prepared =
            BidNoticeBaseAmountSourcePayloadPreparedResult.BatchFailure(
                itemCount = 3,
                errorMessage = "batch failure",
                processedAt = COMPLETED_AT,
            )
        processingJobStub.claimForUpdate = claim

        assertThat(finalizer.finalize(claim, prepared)).isTrue()

        val command = requireNotNull(processingJobStub.completedCommand)
        assertThat(command.status).isEqualTo(NaraSourcePayloadJobStatus.FAILED)
        assertThat(command.itemCount).isEqualTo(3)
        assertThat(command.succeededItemCount).isZero()
        assertThat(command.failedItemCount).isEqualTo(3)
        assertThat(command.excludedItemCount).isZero()
        assertThat(command.errorMessage).isEqualTo("batch failure")
        verify(sourcePayloadPort, never()).normalize(normalizePrepared().command)
    }

    @DisplayName("정규화 결과는 성공, 전체 실패, 부분 실패 상태로 정확히 분기한다")
    @Test
    fun finalize_normalizeResult_mapsEveryTerminalStatus() {
        val cases =
            listOf(
                BidNoticeBaseAmountNormalizeResult(12L, 2, 2, 0, 0) to NaraSourcePayloadJobStatus.PROCESSED,
                BidNoticeBaseAmountNormalizeResult(12L, 2, 0, 2, 0) to NaraSourcePayloadJobStatus.FAILED,
                BidNoticeBaseAmountNormalizeResult(12L, 3, 1, 1, 1) to NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
                BidNoticeBaseAmountNormalizeResult(12L, 0, 0, 0, 0) to NaraSourcePayloadJobStatus.PROCESSED,
            )

        cases.forEach { (normalized, expectedStatus) ->
            val localSourcePort = mock(BidNoticeBaseAmountSourcePayloadPort::class.java)
            val localJobStub = RecordingProcessingJobPort()
            val localFinalizer = BidNoticeBaseAmountSourcePayloadJobFinalizer(localSourcePort, localJobStub.port)
            val claim = claim(itemCount = normalized.itemCount)
            val prepared = normalizePrepared(itemCount = normalized.itemCount)
            localJobStub.claimForUpdate = claim
            `when`(localSourcePort.normalize(prepared.command)).thenReturn(normalized)

            assertThat(localFinalizer.finalize(claim, prepared)).isTrue()

            assertThat(localJobStub.completedCommand?.status).isEqualTo(expectedStatus)
            assertThat(localJobStub.completedCommand?.completedAt).isEqualTo(COMPLETED_AT)
        }
    }

    @DisplayName("정규화 처리 건수 등식이 깨지면 Job을 완료하지 않고 영구 실패한다")
    @Test
    fun finalize_invalidItemCountInvariant_rejectsBeforeJobCompletion() {
        val claim = claim(itemCount = 3)
        val prepared = normalizePrepared(itemCount = 3)
        processingJobStub.claimForUpdate = claim
        `when`(sourcePayloadPort.normalize(prepared.command))
            .thenReturn(BidNoticeBaseAmountNormalizeResult(12L, 3, 1, 1, 0))

        assertThatThrownBy { finalizer.finalize(claim, prepared) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        assertThat(processingJobStub.completedCommand).isNull()
    }

    @DisplayName("잠근 Job의 완료 저장이 실패하면 성공으로 반환하지 않는다")
    @Test
    fun finalize_jobCompletionRejected_throwsInsteadOfReturningSuccess() {
        val claim = claim()
        val prepared = normalizePrepared()
        processingJobStub.claimForUpdate = claim
        `when`(sourcePayloadPort.normalize(prepared.command))
            .thenReturn(BidNoticeBaseAmountNormalizeResult(12L, 0, 0, 0, 0))
        processingJobStub.completeResult = false

        assertThatThrownBy { finalizer.finalize(claim, prepared) }
            .isInstanceOf(IllegalStateException::class.java)
    }

    private fun normalizePrepared(itemCount: Int = 0): BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize =
        BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize(
            BidNoticeBaseAmountNormalizeCommand(
                sourcePayloadId = 12L,
                sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
                requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
                targetBidNoticeId = null,
                requestedBidNtceNo = null,
                requestedBidNtceOrd = null,
                itemCount = itemCount,
                excludedItemCount = 0,
                items = emptyList(),
                failures = emptyList(),
                candidates = emptyList(),
                checkedAt = COMPLETED_AT.minusMinutes(1),
                normalizedAt = COMPLETED_AT,
            ),
        )

    private fun claim(itemCount: Int = 0): NaraSourcePayloadJobClaimResult =
        NaraSourcePayloadJobClaimResult(
            jobId = 11L,
            payloadType = NaraSourcePayloadType.BASE_AMOUNT,
            requestKey = "base-amount:window:202607251020:1",
            processingToken = UUID.fromString("eb655ee9-08ab-4c08-b9ee-612c4a2dcbb7"),
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = COMPLETED_AT.minusSeconds(1),
            itemCount = itemCount,
            collectionRunId = 700L,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            pageNo = 1,
        )

    private class RecordingProcessingJobPort {
        var claimForUpdate: NaraSourcePayloadJobClaimResult? = null
        var completeResult: Boolean = true
        var completedCommand: NaraSourcePayloadJobCompleteCommand? = null

        val port: NaraSourcePayloadProcessingJobPort =
            Proxy.newProxyInstance(
                NaraSourcePayloadProcessingJobPort::class.java.classLoader,
                arrayOf(NaraSourcePayloadProcessingJobPort::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "findClaimForUpdate" -> claimForUpdate
                    "complete" -> {
                        completedCommand = args.single() as NaraSourcePayloadJobCompleteCommand
                        completeResult
                    }

                    else -> error("이 테스트에서 호출하지 않는 공통 Job 포트 메서드입니다. method=${method.name}")
                }
            } as NaraSourcePayloadProcessingJobPort
    }

    private companion object {
        private val COMPLETED_AT = OffsetDateTime.parse("2026-07-25T10:30:00+09:00")
    }
}
