package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.BidNoticeSourcePayloadFailurePort
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.sourcepayload.parser.NaraBidNoticeParseErrorCode
import kr.co.mate.mate_api.application.service.bid.sourcepayload.parser.NaraBidNoticeParseFailure
import kr.co.mate.mate_api.application.service.bid.sourcepayload.parser.NaraBidNoticeParseResult
import kr.co.mate.mate_api.application.service.bid.sourcepayload.parser.NaraBidNoticeParsedItem
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticeSourcePayloadJobFinalizerUnitTest {
    private val bidNoticePort = mock(BidNoticePersistencePort::class.java)
    private val failurePort = mock(BidNoticeSourcePayloadFailurePort::class.java)
    private val collectionRunNoticePort = mock(NaraCollectionRunNoticePort::class.java)
    private val processingJobPort = mock(NaraSourcePayloadProcessingJobPort::class.java)
    private val finalizer =
        BidNoticeSourcePayloadJobFinalizer(
            bidNoticePort,
            failurePort,
            collectionRunNoticePort,
            processingJobPort,
        )
    private val jsonMapper = JsonMapper.builder().build()
    private val claim = claim()

    @Test
    @DisplayName("정상 item만 있으면 공고 목록 Job을 PROCESSED로 완료한다")
    fun finalize_allItemsSucceeded_completesProcessed() {
        val result = pageResult(parsedItems = listOf(parsedItem(0)), itemFailures = emptyList())
        stubClaimAndCompletion(result)

        assertThat(finalizer.finalize(claim, result)).isTrue()

        val command = verifyCompletion(result)
        assertThat(command.status).isEqualTo(NaraSourcePayloadJobStatus.PROCESSED)
        assertThat(command.itemCount).isEqualTo(1)
        assertThat(command.succeededItemCount).isEqualTo(1)
        assertThat(command.failedItemCount).isZero()
        verify(bidNoticePort).upsertAll(org.mockito.ArgumentMatchers.anyList())
        verify(failurePort).saveFailures(emptyList())
    }

    @Test
    @DisplayName("정상과 실패 item이 섞이면 공고를 보존하고 PARTIALLY_PROCESSED로 완료한다")
    fun finalize_mixedItems_completesPartiallyProcessed() {
        val result = pageResult(parsedItems = listOf(parsedItem(0)), itemFailures = listOf(parseFailure(1)))
        stubClaimAndCompletion(result)

        finalizer.finalize(claim, result)

        val command = verifyCompletion(result)
        assertThat(command.status).isEqualTo(NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
        assertThat(command.succeededItemCount).isEqualTo(1)
        assertThat(command.failedItemCount).isEqualTo(1)
        verify(failurePort).saveFailures(
            listOf(
                SourcePayloadFailureSaveCommand(
                    sourcePayloadId = 11L,
                    itemIndex = 1,
                    sourceItemKey = "failed-1",
                    errorCode = NaraBidNoticeParseErrorCode.ITEM_NOT_OBJECT.name,
                    errorField = null,
                    errorMessage = "invalid item",
                    rawItemJson = jsonMapper.readTree("{}"),
                ),
            ),
        )
    }

    @Test
    @DisplayName("정상 item이 없으면 공고 목록 Job을 FAILED로 완료한다")
    fun finalize_allItemsFailed_completesFailed() {
        val result = pageResult(parsedItems = emptyList(), itemFailures = listOf(parseFailure(0), parseFailure(1)))
        stubClaimAndCompletion(result)

        finalizer.finalize(claim, result)

        val command = verifyCompletion(result)
        assertThat(command.status).isEqualTo(NaraSourcePayloadJobStatus.FAILED)
        assertThat(command.succeededItemCount).isZero()
        assertThat(command.failedItemCount).isEqualTo(2)
    }

    @Test
    @DisplayName("stale token worker는 공고·실패·Job 상태를 변경하지 않는다")
    fun finalize_staleToken_skipsAllWrites() {
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(null)

        assertThat(finalizer.finalize(claim, pageResult(listOf(parsedItem(0)), emptyList()))).isFalse()

        verifyNoInteractions(bidNoticePort, failurePort, collectionRunNoticePort)
    }

    private fun stubClaimAndCompletion(result: BidNoticeSourcePayloadPreparedResult.Page) {
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        doReturn(true).`when`(processingJobPort).complete(
            kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand(
                jobId = claim.jobId,
                processingToken = claim.processingToken,
                status =
                    when {
                        result.parseResult.itemFailures.isEmpty() -> NaraSourcePayloadJobStatus.PROCESSED
                        result.parseResult.parsedItems.isEmpty() -> NaraSourcePayloadJobStatus.FAILED
                        else -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                    },
                itemCount = result.itemCount,
                succeededItemCount = result.parseResult.parsedItems.size,
                failedItemCount = result.parseResult.itemFailures.size,
                excludedItemCount = 0,
                completedAt = result.processedAt,
            ),
        )
    }

    private fun verifyCompletion(
        result: BidNoticeSourcePayloadPreparedResult.Page,
    ): kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand {
        val expected = completionCommand(result)
        verify(processingJobPort).complete(expected)
        return expected
    }

    private fun completionCommand(result: BidNoticeSourcePayloadPreparedResult.Page) =
        kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand(
            jobId = claim.jobId,
            processingToken = claim.processingToken,
            status =
                when {
                    result.parseResult.itemFailures.isEmpty() -> NaraSourcePayloadJobStatus.PROCESSED
                    result.parseResult.parsedItems.isEmpty() -> NaraSourcePayloadJobStatus.FAILED
                    else -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                },
            itemCount = result.itemCount,
            succeededItemCount = result.parseResult.parsedItems.size,
            failedItemCount = result.parseResult.itemFailures.size,
            excludedItemCount = 0,
            completedAt = result.processedAt,
        )

    private fun pageResult(
        parsedItems: List<NaraBidNoticeParsedItem>,
        itemFailures: List<NaraBidNoticeParseFailure>,
    ): BidNoticeSourcePayloadPreparedResult.Page =
        BidNoticeSourcePayloadPreparedResult.Page(
            sourcePayloadId = 11L,
            itemCount = parsedItems.size + itemFailures.size,
            processedAt = OffsetDateTime.parse("2026-07-15T09:00:01+09:00"),
            collectionRunId = null,
            collectionOperation = null,
            parseResult = NaraBidNoticeParseResult(parsedItems, itemFailures),
        )

    private fun parsedItem(index: Int) =
        NaraBidNoticeParsedItem(
            itemIndex = index,
            bidNtceNo = "2026-$index",
            bidNtceOrd = "00",
            sourceItemKey = "2026-$index-00",
            rawItemJson = jsonMapper.readTree("{\"bidNtceNm\":\"notice-$index\"}"),
        )

    private fun parseFailure(index: Int) =
        NaraBidNoticeParseFailure(
            itemIndex = index,
            sourceItemKey = "failed-$index",
            errorCode = NaraBidNoticeParseErrorCode.ITEM_NOT_OBJECT,
            errorField = null,
            errorMessage = "invalid item",
            rawItemJson = jsonMapper.readTree("{}"),
        )

    private fun claim() =
        NaraSourcePayloadJobClaimResult(
            jobId = 10L,
            payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
            requestKey = "request-key",
            processingToken = UUID.randomUUID(),
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = OffsetDateTime.parse("2026-07-15T09:00:00+09:00"),
            itemCount = 1,
            collectionRunId = null,
            collectionOperation = null,
            pageNo = null,
        )
}
