package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParseFailure
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParsedItem
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitPayloadParser
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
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
    private val collectionRunNoticePort: NaraCollectionRunNoticePort,
    private val payloadParser: NaraBidNoticeLicenseLimitPayloadParser,
    private val clock: Clock,
) : BidNoticeLicenseLimitSourcePayloadIngestionUseCase {
    /**
     * 같은 requestKey가 이미 처리 완료 상태면 기존 결과를 반환하고, 신규 또는 미처리 요청이면 정규화까지 진행한다.
     */
    override fun ingest(command: BidNoticeLicenseLimitSourcePayloadIngestCommand): BidNoticeLicenseLimitSourcePayloadIngestResult {
        validateCommand(command)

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

        val scopedParseResult = filterByCollectionRunScope(saved, parseResult.parsedItems, parseResult.itemFailures)
        val normalizeResult =
            sourcePayloadPort.normalize(
                BidNoticeLicenseLimitNormalizeCommand(
                    sourcePayloadId = saved.id,
                    parsedItems = scopedParseResult.items.map { it.toNormalizeItem() },
                    itemFailures = scopedParseResult.failures.map { it.toNormalizeFailure() },
                    itemCount = parseResult.itemCount,
                    normalizedAt = processedAt,
                ),
            )

        return normalizeResult.toIngestResult(duplicate = duplicate)
    }

    /**
     * 기간 기준 요청은 현재 수집 실행에 포함된 공고 item만 정규화한다.
     *
     * 범위 밖 정상 item은 원문에 보존하되 성공과 실패 집계에서 제외한다.
     */
    private fun filterByCollectionRunScope(
        saved: BidNoticeLicenseLimitSourcePayloadResult,
        parsedItems: List<NaraBidNoticeLicenseLimitParsedItem>,
        itemFailures: List<NaraBidNoticeLicenseLimitParseFailure>,
    ): ScopedLicenseLimitParseResult {
        if (saved.requestScope == BidNoticeLicenseLimitRequestScope.BID_NOTICE) {
            return ScopedLicenseLimitParseResult(parsedItems, itemFailures)
        }

        val collectionRunId =
            saved.collectionRunId
                ?: throw MateException(
                    GlobalErrorCode.INTERNAL_SERVER_ERROR,
                    "WINDOW 면허제한 원문 JSON 저장 데이터에 collectionRunId가 없습니다. id=${saved.id}",
                )
        val noticeKeys = collectionRunNoticePort.findNoticeKeys(collectionRunId)

        return ScopedLicenseLimitParseResult(
            items = parsedItems.filter { item -> BidNoticeSourceKey(item.bidNtceNo, item.bidNtceOrd) in noticeKeys },
            failures = itemFailures.filter { failure -> failure.isInScopeOrUnidentifiable(noticeKeys) },
        )
    }

    private fun NaraBidNoticeLicenseLimitParseFailure.isInScopeOrUnidentifiable(noticeKeys: Set<BidNoticeSourceKey>): Boolean {
        val noticeNo = bidNtceNo?.takeIf { it.isNotBlank() } ?: return true
        val noticeOrder = bidNtceOrd?.takeIf { it.isNotBlank() } ?: return true

        return BidNoticeSourceKey(noticeNo, noticeOrder) in noticeKeys
    }

    /**
     * 단건 조회와 window 조회는 원문 JSON 저장 row의 기준 공고번호 요구사항이 다르다.
     */
    private fun validateCommand(command: BidNoticeLicenseLimitSourcePayloadIngestCommand) {
        if (command.requestScope == BidNoticeLicenseLimitRequestScope.BID_NOTICE) {
            requireNotBlank(command.bidNtceNo, "requestScope가 BID_NOTICE이면 bidNtceNo는 필수입니다.")
            requireNotBlank(command.bidNtceOrd, "requestScope가 BID_NOTICE이면 bidNtceOrd는 필수입니다.")
        }

        val hasRunId = command.collectionRunId != null
        val hasOperation = command.collectionOperation != null
        if (command.requestScope == BidNoticeLicenseLimitRequestScope.WINDOW && (!hasRunId || !hasOperation)) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "requestScope가 WINDOW이면 collectionRunId와 collectionOperation은 필수입니다.")
        }
        if (hasRunId != hasOperation) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "collectionRunId와 collectionOperation은 함께 전달해야 합니다.")
        }
        if (command.collectionOperation != null && command.collectionOperation != NaraCollectionRunOperation.LICENSE_LIMIT) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "면허제한 원문 JSON 저장은 LICENSE_LIMIT 작업만 허용합니다.")
        }
    }

    private fun requireNotBlank(
        value: String?,
        message: String,
    ) {
        if (value.isNullOrBlank()) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
        }
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    private data class ScopedLicenseLimitParseResult(
        val items: List<NaraBidNoticeLicenseLimitParsedItem>,
        val failures: List<NaraBidNoticeLicenseLimitParseFailure>,
    )
}
