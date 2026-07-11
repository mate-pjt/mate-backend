package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadProcessResult
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadProcessingUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseFailure
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParsedItem
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionPayloadParser
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 저장된 참가가능지역 원문 JSON을 읽어 공고별 참가가능지역 row로 정규화하는 application service다.
 */
@Service
class BidNoticeParticipationRegionSourcePayloadProcessingService(
    private val sourcePayloadPort: BidNoticeParticipationRegionSourcePayloadPort,
    private val collectionRunNoticePort: NaraCollectionRunNoticePort,
    private val payloadParser: NaraBidNoticeParticipationRegionPayloadParser,
    private val regionMatcher: BidNoticeParticipationRegionMatcher,
    private val writer: BidNoticeParticipationRegionSourcePayloadWriter,
    private val clock: Clock,
) : BidNoticeParticipationRegionSourcePayloadProcessingUseCase {
    /**
     * RECEIVED 상태인 저장 데이터만 처리한다. 완료/실패 상태는 중복 event나 recovery 재진입에서 건너뛴다.
     */
    override fun process(sourcePayloadId: Long): BidNoticeParticipationRegionSourcePayloadProcessResult {
        val saved =
            sourcePayloadPort.findById(sourcePayloadId)
                ?: return BidNoticeParticipationRegionSourcePayloadProcessResult.skipped(sourcePayloadId)

        if (saved.status != BidNoticeParticipationRegionSourcePayloadStatus.RECEIVED) {
            return BidNoticeParticipationRegionSourcePayloadProcessResult.skipped(sourcePayloadId, saved.status)
        }

        return try {
            processReceivedPayload(saved)
        } catch (exception: RuntimeException) {
            markUnexpectedFailure(saved, exception)
        }
    }

    private fun processReceivedPayload(
        saved: BidNoticeParticipationRegionSourcePayloadResult,
    ): BidNoticeParticipationRegionSourcePayloadProcessResult {
        val parseResult = payloadParser.parse(saved.payloadJson)
        val processedAt = now()

        parseResult.batchFailure?.let { failure ->
            val failed =
                writer.markBatchFailed(
                    BidNoticeParticipationRegionSourcePayloadMarkFailedCommand(
                        id = saved.id,
                        processedAt = processedAt,
                        itemCount = parseResult.itemCount,
                        errorMessage = failure.errorMessage,
                    ),
                )

            return BidNoticeParticipationRegionSourcePayloadProcessResult(
                sourcePayloadId = failed.id,
                processed = true,
                status = failed.status,
            )
        }

        val scopedParseResult = filterByCollectionRunScope(saved, parseResult.parsedItems, parseResult.itemFailures)
        val normalized =
            writer.normalize(
                BidNoticeParticipationRegionNormalizeCommand(
                    sourcePayloadId = saved.id,
                    parsedItems =
                        scopedParseResult.items.map { parsedItem ->
                            parsedItem.toNormalizeItem(regionMatcher.match(parsedItem.rawRegionName))
                        },
                    itemFailures = scopedParseResult.failures.map { it.toNormalizeFailure() },
                    itemCount = parseResult.itemCount,
                    normalizedAt = processedAt,
                ),
            )

        return BidNoticeParticipationRegionSourcePayloadProcessResult(
            sourcePayloadId = normalized.sourcePayloadId,
            processed = true,
            status = normalized.status,
        )
    }

    /**
     * 기간 기준 요청은 현재 수집 실행에 포함된 공고 item만 지역명 매칭과 정규화 대상으로 삼는다.
     *
     * 범위 밖 정상 item은 원문에 보존하되 성공과 실패 집계에서 제외한다.
     */
    private fun filterByCollectionRunScope(
        saved: BidNoticeParticipationRegionSourcePayloadResult,
        parsedItems: List<NaraBidNoticeParticipationRegionParsedItem>,
        itemFailures: List<NaraBidNoticeParticipationRegionParseFailure>,
    ): ScopedParticipationRegionParseResult {
        if (saved.requestScope == BidNoticeParticipationRegionRequestScope.BID_NOTICE) {
            return ScopedParticipationRegionParseResult(parsedItems, itemFailures)
        }

        val collectionRunId =
            saved.collectionRunId
                ?: throw MateException(
                    GlobalErrorCode.INTERNAL_SERVER_ERROR,
                    "WINDOW 참가가능지역 원문 JSON 저장 데이터에 collectionRunId가 없습니다. id=${saved.id}",
                )
        val noticeKeys = collectionRunNoticePort.findNoticeKeys(collectionRunId)

        return ScopedParticipationRegionParseResult(
            items = parsedItems.filter { item -> BidNoticeSourceKey(item.bidNtceNo, item.bidNtceOrd) in noticeKeys },
            failures = itemFailures.filter { failure -> failure.isInScopeOrUnidentifiable(noticeKeys) },
        )
    }

    private fun NaraBidNoticeParticipationRegionParseFailure.isInScopeOrUnidentifiable(noticeKeys: Set<BidNoticeSourceKey>): Boolean {
        val noticeNo = bidNtceNo?.takeIf { it.isNotBlank() } ?: return true
        val noticeOrder = bidNtceOrd?.takeIf { it.isNotBlank() } ?: return true

        return BidNoticeSourceKey(noticeNo, noticeOrder) in noticeKeys
    }

    private fun markUnexpectedFailure(
        saved: BidNoticeParticipationRegionSourcePayloadResult,
        exception: RuntimeException,
    ): BidNoticeParticipationRegionSourcePayloadProcessResult {
        AppLog.error(
            log,
            "PARTICIPATION_REGION_PROCESSING_FAILURE",
            "참가가능지역 원문 JSON 처리 중 예상하지 못한 오류가 발생했습니다. id=${saved.id}",
            exception,
        )
        val failed =
            writer.markBatchFailed(
                BidNoticeParticipationRegionSourcePayloadMarkFailedCommand(
                    id = saved.id,
                    processedAt = now(),
                    itemCount = saved.itemCount,
                    errorMessage = UNEXPECTED_PROCESSING_ERROR_MESSAGE,
                ),
            )

        return BidNoticeParticipationRegionSourcePayloadProcessResult(
            sourcePayloadId = failed.id,
            processed = true,
            status = failed.status,
        )
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    private data class ScopedParticipationRegionParseResult(
        val items: List<NaraBidNoticeParticipationRegionParsedItem>,
        val failures: List<NaraBidNoticeParticipationRegionParseFailure>,
    )

    private companion object {
        private const val UNEXPECTED_PROCESSING_ERROR_MESSAGE = "참가가능지역 원문 JSON 처리 중 예상하지 못한 오류가 발생했습니다."
        private val log = LoggerFactory.getLogger(BidNoticeParticipationRegionSourcePayloadProcessingService::class.java)
    }
}
