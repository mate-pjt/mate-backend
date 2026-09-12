package kr.co.mate.mate_api.application.service.bid.participationregion.job

import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionNormalizeResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticeParticipationRegionSourcePayloadJobFinalizerUnitTest {
    private val sourcePayloadPort = mock(BidNoticeParticipationRegionSourcePayloadPort::class.java)
    private val processingJobPort = mock(NaraSourcePayloadProcessingJobPort::class.java)
    private val finalizer =
        BidNoticeParticipationRegionSourcePayloadJobFinalizer(
            sourcePayloadPort,
            processingJobPort,
            kr.co.mate.mate_api.application.service.nara.sourcepayloadjob
                .normalizationOnlyWriteGuard(),
        )
    private val claim = claim()

    @Test
    @DisplayName("정상 정규화 결과는 제외 건수를 계산해 Job 완료 command로 변환한다")
    fun finalize_normalizeResult_completesJobWithExcludedCount() {
        val command =
            BidNoticeParticipationRegionNormalizeCommand(
                sourcePayloadId = 20L,
                parsedItems = emptyList(),
                itemFailures = emptyList(),
                itemCount = 5,
                normalizedAt = OffsetDateTime.parse("2026-07-13T10:00:01+09:00"),
            )
        val normalized =
            BidNoticeParticipationRegionNormalizeResult(
                sourcePayloadId = 20L,
                itemCount = 5,
                succeededItemCount = 3,
                failedItemCount = 1,
                normalizedRegionCount = 3,
            )
        val expected =
            NaraSourcePayloadJobCompleteCommand(
                jobId = claim.jobId,
                processingToken = claim.processingToken,
                status = NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
                itemCount = 5,
                succeededItemCount = 3,
                failedItemCount = 1,
                excludedItemCount = 1,
                completedAt = command.normalizedAt,
            )
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        `when`(sourcePayloadPort.normalize(command)).thenReturn(normalized)
        org.mockito.Mockito
            .doReturn(true)
            .`when`(processingJobPort)
            .complete(expected)

        assertThat(finalizer.finalize(claim, BidNoticeParticipationRegionSourcePayloadPreparedResult.Normalize(command))).isTrue()

        verify(processingJobPort).complete(expected)
        assertThat(expected.status).isEqualTo(NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
        assertThat(expected.excludedItemCount).isEqualTo(1)
    }

    @Test
    @DisplayName("정규화 결과 건수 합계가 원문 건수를 넘으면 영구 처리 실패로 분류한다")
    fun finalize_normalizeResultWithInvalidCounts_throwsPermanentFailure() {
        val command =
            BidNoticeParticipationRegionNormalizeCommand(
                sourcePayloadId = 20L,
                parsedItems = emptyList(),
                itemFailures = emptyList(),
                itemCount = 1,
                normalizedAt = OffsetDateTime.parse("2026-07-13T10:00:01+09:00"),
            )
        val normalized =
            BidNoticeParticipationRegionNormalizeResult(
                sourcePayloadId = 20L,
                itemCount = 1,
                succeededItemCount = 2,
                failedItemCount = 0,
                normalizedRegionCount = 2,
            )
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        `when`(sourcePayloadPort.normalize(command)).thenReturn(normalized)

        assertThatThrownBy { finalizer.finalize(claim, BidNoticeParticipationRegionSourcePayloadPreparedResult.Normalize(command)) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
    }

    @Test
    @DisplayName("Job 완료 저장이 실패하면 확정 결과를 성공으로 반환하지 않고 오류를 던진다")
    fun finalize_completionReturnsFalse_throwsStateError() {
        val command =
            BidNoticeParticipationRegionNormalizeCommand(
                sourcePayloadId = 20L,
                parsedItems = emptyList(),
                itemFailures = emptyList(),
                itemCount = 1,
                normalizedAt = OffsetDateTime.parse("2026-07-13T10:00:01+09:00"),
            )
        val normalized =
            BidNoticeParticipationRegionNormalizeResult(
                sourcePayloadId = 20L,
                itemCount = 1,
                succeededItemCount = 1,
                failedItemCount = 0,
                normalizedRegionCount = 1,
            )
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        `when`(sourcePayloadPort.normalize(command)).thenReturn(normalized)
        val expected =
            NaraSourcePayloadJobCompleteCommand(
                jobId = claim.jobId,
                processingToken = claim.processingToken,
                status = NaraSourcePayloadJobStatus.PROCESSED,
                itemCount = 1,
                succeededItemCount = 1,
                failedItemCount = 0,
                excludedItemCount = 0,
                completedAt = command.normalizedAt,
            )
        org.mockito.Mockito
            .doReturn(false)
            .`when`(processingJobPort)
            .complete(expected)

        assertThatThrownBy { finalizer.finalize(claim, BidNoticeParticipationRegionSourcePayloadPreparedResult.Normalize(command)) }
            .isInstanceOf(IllegalStateException::class.java)
    }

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
