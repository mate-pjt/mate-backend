package kr.co.mate.mate_api.adapter.out.persistence.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime

class BidNoticeBaseAmountSectionCollectionFactsReaderTest {
    private val successReader = mock(BidNoticeBaseAmountSectionSuccessFactsReader::class.java)
    private val attemptReader = mock(BidNoticeBaseAmountSectionAttemptFactsReader::class.java)
    private val reader = BidNoticeBaseAmountSectionCollectionFactsReader(successReader, attemptReader)

    @Test
    fun `현재 시도가 없으면 마지막 성공만 반환한다`() {
        `when`(successReader.read(STATE, emptySet()))
            .thenReturn(BidNoticeBaseAmountSuccessFacts(setOf(10L), AT, 7L))
        `when`(attemptReader.findLatest(STATE.bidNoticeId)).thenReturn(null)

        val facts = reader.read(STATE, emptySet())

        assertThat(facts.requestExists).isFalse()
        assertThat(facts.lastSuccessfulAt).isEqualTo(AT)
    }

    @Test
    fun `같은 성공 run의 다른 payload 시도는 C006이다`() {
        val attempt = attempt(sourcePayloadId = 11L)
        `when`(successReader.read(STATE, emptySet()))
            .thenReturn(BidNoticeBaseAmountSuccessFacts(setOf(10L), AT, 7L))
        `when`(attemptReader.findLatest(STATE.bidNoticeId)).thenReturn(attempt)

        assertThatThrownBy { reader.read(STATE, emptySet()) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    private fun attempt(sourcePayloadId: Long) =
        BidNoticeBaseAmountAttemptFacts(
            kind = BidNoticeBaseAmountAttemptKind.AUTOMATIC,
            id = 1L,
            collectionRunId = 7L,
            requestKey = "request-key",
            sourcePayloadId = sourcePayloadId,
            externalFailure = false,
            updatedAt = AT,
            manualStatus = null,
            processingJobId = 20L,
            payloadProcessingJobId = 20L,
            payloadManualRequestId = null,
            payloadId = sourcePayloadId,
            payloadCollectionRunId = 7L,
            payloadRequestKey = "request-key",
            fetchedAt = AT,
            joinedJobId = 20L,
            jobStatus = null,
            runStatus = NaraCollectionRunStatus.COMPLETED,
            operationStatus = NaraCollectionRunOperationStatus.COMPLETED,
        )

    private companion object {
        val AT: OffsetDateTime = OffsetDateTime.parse("2026-08-18T09:00:00+09:00")
        val STATE =
            BidNoticeBaseAmountCollectionState(
                id = 1L,
                bidNoticeId = 2L,
                publicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
                lastCheckedAt = AT,
                lastCompleteSnapshotAt = null,
                lastCompleteSourcePayloadId = null,
                nextCheckAt = null,
                recheckEndedAt = null,
                recheckEndReason = null,
            )
    }
}
