package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitPayloadParser
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 면허제한 원문 저장과 즉시 정규화를 조립하는 application service다.
 *
 * 원문 snapshot은 먼저 저장하고, 신규 요청이면 parser와 정규화 저장 adapter를 이어서 실행한다.
 */
@Service
class BidNoticeLicenseLimitSourcePayloadIngestionService(
    private val sourcePayloadPort: BidNoticeLicenseLimitSourcePayloadPort,
    private val payloadParser: NaraBidNoticeLicenseLimitPayloadParser,
    private val clock: Clock,
) : BidNoticeLicenseLimitSourcePayloadIngestionUseCase {
    /**
     * 같은 requestKey가 이미 처리 완료 상태면 기존 결과를 반환하고, 신규 또는 미처리 요청이면 정규화까지 진행한다.
     */
    override fun ingest(command: BidNoticeLicenseLimitSourcePayloadIngestCommand): BidNoticeLicenseLimitSourcePayloadIngestResult {
        val saved = sourcePayloadPort.insertIfAbsent(command.toInsertCommand(savedAt = now(), zoneId = clock.zone))
        if (saved.duplicate && saved.status != BidNoticeLicenseLimitSourcePayloadStatus.RECEIVED) {
            return saved.toIngestResult()
        }

        val payloadJson = if (saved.duplicate) saved.payloadJson else command.payloadJson

        return processSavedPayload(saved, payloadJson, duplicate = saved.duplicate)
    }

    private fun processSavedPayload(
        saved: BidNoticeLicenseLimitSourcePayloadResult,
        payloadJson: JsonNode,
        duplicate: Boolean,
    ): BidNoticeLicenseLimitSourcePayloadIngestResult {
        val parseResult = payloadParser.parse(payloadJson)
        val processedAt = now()

        parseResult.batchFailure?.let { failure ->
            return sourcePayloadPort
                .markBatchFailed(
                    BidNoticeLicenseLimitSourcePayloadMarkFailedCommand(
                        id = saved.id,
                        processedAt = processedAt,
                        itemCount = parseResult.itemCount,
                        errorMessage = failure.errorMessage,
                    ),
                ).toIngestResult(duplicate = duplicate)
        }

        val normalizeResult =
            sourcePayloadPort.normalize(
                BidNoticeLicenseLimitNormalizeCommand(
                    sourcePayloadId = saved.id,
                    parsedItems = parseResult.parsedItems.map { it.toNormalizeItem() },
                    itemFailures = parseResult.itemFailures.map { it.toNormalizeFailure() },
                    itemCount = parseResult.itemCount,
                    normalizedAt = processedAt,
                ),
            )

        return normalizeResult.toIngestResult(duplicate = duplicate)
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)
}
