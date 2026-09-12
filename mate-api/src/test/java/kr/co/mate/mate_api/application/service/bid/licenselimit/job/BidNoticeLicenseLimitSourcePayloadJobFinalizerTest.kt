package kr.co.mate.mate_api.application.service.bid.licenselimit.job

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitNormalizeResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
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
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticeLicenseLimitSourcePayloadJobFinalizerTest {
    private val normalizationCoordinator = mock(BidNoticeLicenseLimitNormalizationCoordinator::class.java)
    private val processingJobPort = mock(NaraSourcePayloadProcessingJobPort::class.java)
    private val finalizer =
        BidNoticeLicenseLimitSourcePayloadJobFinalizer(
            normalizationCoordinator,
            processingJobPort,
            kr.co.mate.mate_api.application.service.nara.sourcepayloadjob
                .normalizationOnlyWriteGuard(),
        )
    private val claim = claim()

    @Test
    @DisplayName("응답 전체 오류는 FAILED와 전체 실패 건수를 오류 메시지와 함께 확정한다")
    fun finalize_batchFailure_completesFailedAtomically() {
        val result =
            BidNoticeLicenseLimitSourcePayloadPreparedResult.BatchFailure(
                itemCount = 3,
                errorMessage = "batch failure",
                processedAt = COMPLETED_AT,
            )
        val expected = completion(NaraSourcePayloadJobStatus.FAILED, 3, 0, 3, 0, "batch failure")
        stubClaimAndCompletion(expected)

        assertThat(finalizer.finalize(claim, result)).isTrue()

        verify(processingJobPort).complete(expected)
        verifyNoInteractions(normalizationCoordinator)
    }

    @Test
    @DisplayName("정상과 실패 item이 섞인 WINDOW 결과는 제외 건수와 함께 PARTIALLY_PROCESSED로 확정한다")
    fun finalize_windowMixedResult_completesPartiallyProcessedWithExcludedCount() {
        val prepared = normalizePrepared(BidNoticeLicenseLimitRequestScope.WINDOW)
        val expected = completion(NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED, 4, 1, 1, 2)
        stubClaimAndCompletion(expected)
        `when`(normalizationCoordinator.normalize(prepared.command)).thenReturn(normalizeResult(4, 1, 1))

        finalizer.finalize(claim, prepared)

        verify(processingJobPort).complete(expected)
    }

    @Test
    @DisplayName("정상 반영이 없고 실패 item이 있으면 FAILED로 확정한다")
    fun finalize_allItemsFailed_completesFailed() {
        val prepared = normalizePrepared(BidNoticeLicenseLimitRequestScope.BID_NOTICE)
        val expected = completion(NaraSourcePayloadJobStatus.FAILED, 2, 0, 2, 0)
        stubClaimAndCompletion(expected)
        `when`(normalizationCoordinator.normalize(prepared.command)).thenReturn(normalizeResult(2, 0, 2))

        finalizer.finalize(claim, prepared)

        verify(processingJobPort).complete(expected)
    }

    @Test
    @DisplayName("모든 item이 정상 반영되면 PROCESSED로 확정한다")
    fun finalize_allItemsSucceeded_completesProcessed() {
        val prepared = normalizePrepared(BidNoticeLicenseLimitRequestScope.BID_NOTICE)
        val expected = completion(NaraSourcePayloadJobStatus.PROCESSED, 2, 2, 0, 0)
        stubClaimAndCompletion(expected)
        `when`(normalizationCoordinator.normalize(prepared.command)).thenReturn(normalizeResult(2, 2, 0))

        finalizer.finalize(claim, prepared)

        verify(processingJobPort).complete(expected)
    }

    @Test
    @DisplayName("WINDOW의 모든 item이 범위 밖이면 PROCESSED와 제외 건수로 확정한다")
    fun finalize_allItemsExcluded_completesProcessedWithExcludedCount() {
        val prepared = normalizePrepared(BidNoticeLicenseLimitRequestScope.WINDOW)
        val expected = completion(NaraSourcePayloadJobStatus.PROCESSED, 3, 0, 0, 3)
        stubClaimAndCompletion(expected)
        `when`(normalizationCoordinator.normalize(prepared.command)).thenReturn(normalizeResult(3, 0, 0))

        finalizer.finalize(claim, prepared)

        verify(processingJobPort).complete(expected)
    }

    @Test
    @DisplayName("BID_NOTICE 결과에 제외 item이 생기면 시스템 불변식 오류로 중단한다")
    fun finalize_bidNoticeWithExcludedItem_throwsPermanentException() {
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        val prepared = normalizePrepared(BidNoticeLicenseLimitRequestScope.BID_NOTICE)
        `when`(normalizationCoordinator.normalize(prepared.command)).thenReturn(normalizeResult(2, 1, 0))

        assertThatThrownBy {
            finalizer.finalize(claim, prepared)
        }.isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        verify(processingJobPort).findClaimForUpdate(claim.jobId, claim.processingToken)
        verifyNoMoreInteractions(processingJobPort)
    }

    @Test
    @DisplayName("정상과 실패 건수가 원문 건수를 초과하면 영구 불변식 오류로 중단한다")
    fun finalize_windowWithNegativeExcludedCount_throwsPermanentException() {
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        val prepared = normalizePrepared(BidNoticeLicenseLimitRequestScope.WINDOW)
        `when`(normalizationCoordinator.normalize(prepared.command)).thenReturn(normalizeResult(2, 2, 1))

        assertThatThrownBy {
            finalizer.finalize(claim, prepared)
        }.isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        verify(processingJobPort).findClaimForUpdate(claim.jobId, claim.processingToken)
        verifyNoMoreInteractions(processingJobPort)
    }

    @Test
    @DisplayName("이전 token의 worker는 정규화 결과와 Job 상태를 쓰지 않는다")
    fun finalize_staleToken_skipsAllWrites() {
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(null)

        assertThat(finalizer.finalize(claim, normalizePrepared(BidNoticeLicenseLimitRequestScope.BID_NOTICE))).isFalse()

        verifyNoInteractions(normalizationCoordinator)
        verify(processingJobPort).findClaimForUpdate(claim.jobId, claim.processingToken)
        verifyNoMoreInteractions(processingJobPort)
    }

    private fun stubClaimAndCompletion(expected: NaraSourcePayloadJobCompleteCommand) {
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        `when`(processingJobPort.complete(expected)).thenReturn(true)
    }

    private fun completion(
        status: NaraSourcePayloadJobStatus,
        itemCount: Int,
        succeededItemCount: Int,
        failedItemCount: Int,
        excludedItemCount: Int,
        errorMessage: String? = null,
    ) = NaraSourcePayloadJobCompleteCommand(
        jobId = claim.jobId,
        processingToken = claim.processingToken,
        status = status,
        itemCount = itemCount,
        succeededItemCount = succeededItemCount,
        failedItemCount = failedItemCount,
        excludedItemCount = excludedItemCount,
        completedAt = COMPLETED_AT,
        errorMessage = errorMessage,
    )

    private fun normalizePrepared(requestScope: BidNoticeLicenseLimitRequestScope) =
        BidNoticeLicenseLimitSourcePayloadPreparedResult.Normalize(
            command =
                BidNoticeLicenseLimitNormalizeCommand(
                    sourcePayloadId = 11L,
                    parsedItems = emptyList(),
                    itemFailures = emptyList(),
                    itemCount = 0,
                    normalizedAt = COMPLETED_AT,
                ),
            requestScope = requestScope,
        )

    private fun normalizeResult(
        itemCount: Int,
        succeededItemCount: Int,
        failedItemCount: Int,
    ) = BidNoticeLicenseLimitNormalizeResult(11L, itemCount, succeededItemCount, failedItemCount, 0, 0, 0, 0)

    private fun claim() =
        NaraSourcePayloadJobClaimResult(
            jobId = 101L,
            payloadType = NaraSourcePayloadType.LICENSE_LIMIT,
            requestKey = "request-key",
            processingToken = UUID.randomUUID(),
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = COMPLETED_AT.minusMinutes(1),
            itemCount = 0,
            collectionRunId = null,
            collectionOperation = null,
            pageNo = null,
        )

    private companion object {
        private val COMPLETED_AT = OffsetDateTime.parse("2026-07-15T10:00:00+09:00")
    }
}
