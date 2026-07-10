package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadProcessResult
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadProcessingUseCase
import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionPayloadParser
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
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

        val normalized =
            writer.normalize(
                BidNoticeParticipationRegionNormalizeCommand(
                    sourcePayloadId = saved.id,
                    parsedItems =
                        parseResult.parsedItems.map { parsedItem ->
                            parsedItem.toNormalizeItem(regionMatcher.match(parsedItem.rawRegionName))
                        },
                    itemFailures = parseResult.itemFailures.map { it.toNormalizeFailure() },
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

    private companion object {
        private const val UNEXPECTED_PROCESSING_ERROR_MESSAGE = "참가가능지역 원문 JSON 처리 중 예상하지 못한 오류가 발생했습니다."
        private val log = LoggerFactory.getLogger(BidNoticeParticipationRegionSourcePayloadProcessingService::class.java)
    }
}
