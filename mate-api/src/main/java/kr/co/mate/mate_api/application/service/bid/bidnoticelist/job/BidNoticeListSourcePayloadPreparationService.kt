package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.BidNoticeSourceVersionConflictException
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.BidNoticeConstructionCapabilityLimitPreparationResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.BidNoticeConstructionCapabilityLimitPreparationService
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseFailure
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListPayloadParser
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 공고 목록 원문을 파싱하고 DB 쓰기 전 준비 결과로 변환한다. */
@Service
class BidNoticeListSourcePayloadPreparationService(
    private val parser: NaraBidNoticeListPayloadParser,
    private val constructionCapabilityPreparationService: BidNoticeConstructionCapabilityLimitPreparationService,
    private val clock: Clock,
) {
    fun prepare(
        sourcePayload: BidNoticeListSourcePayloadResult,
        expectedBusinessType: BidType,
    ): BidNoticeListSourcePayloadPreparedResult {
        val parseResult = parser.parse(sourcePayload.payloadJson, expectedBusinessType)
        val processedAt = OffsetDateTime.now(clock)
        val batchFailure = parseResult.batchFailure
        if (batchFailure != null) {
            return BidNoticeListSourcePayloadPreparedResult.BatchFailure(
                sourcePayloadId = sourcePayload.id,
                itemCount = sourcePayload.itemCount,
                processedAt = processedAt,
                errorMessage =
                    (
                        "batchFailure code=${batchFailure.errorCode.name}, " +
                            "field=${batchFailure.errorField ?: ""}, message=${batchFailure.errorMessage}"
                    ).take(MAX_ERROR_MESSAGE_LENGTH),
            )
        }

        val preparedParseResult = prepareConstructionCapabilityLimits(parseResult)
        val preparedItemCount = preparedParseResult.parseResult.parsedItems.size + preparedParseResult.parseResult.itemFailures.size
        if (preparedItemCount != sourcePayload.itemCount) {
            throw NaraSourcePayloadJobPermanentException(
                "공고 목록 원문 item 수와 파싱 결과 건수가 일치하지 않습니다. " +
                    "sourcePayloadId=${sourcePayload.id}, itemCount=${sourcePayload.itemCount}, preparedItemCount=$preparedItemCount",
            )
        }
        val preparedNotices =
            try {
                preparedParseResult.preparedNotices.consolidatePreparedNotices()
            } catch (exception: BidNoticeSourceVersionConflictException) {
                throw NaraSourcePayloadJobPermanentException(
                    "공고 목록 원문 안에 같은 버전의 서로 다른 공고가 있습니다. " +
                        "sourcePayloadId=${sourcePayload.id}, cause=${exception.message}",
                )
            }

        return BidNoticeListSourcePayloadPreparedResult.Page(
            sourcePayloadId = sourcePayload.id,
            itemCount = sourcePayload.itemCount,
            processedAt = processedAt,
            collectionRunId = sourcePayload.collectionRunId,
            collectionOperation = sourcePayload.collectionOperation,
            parseResult = preparedParseResult.parseResult,
            upsertCommands = preparedNotices.map { it.upsertCommand },
            attachmentReplacements = preparedNotices.map { it.attachmentReplacement },
            constructionCapabilityLimitReplacements =
                preparedNotices.map { it.constructionCapabilityLimitReplacement },
        )
    }

    private fun prepareConstructionCapabilityLimits(parseResult: NaraBidNoticeListParseResult): PreparedItems {
        val successfulItems = mutableListOf<NaraBidNoticeListParsedItem>()
        val itemFailures = parseResult.itemFailures.toMutableList()
        val preparedNotices = mutableListOf<BidNoticeListPreparedNotice>()
        val preparationResults =
            constructionCapabilityPreparationService.prepareAll(parseResult.parsedItems.map { it.rawItemJson })

        parseResult.parsedItems.zip(preparationResults).forEach { (item, result) ->
            when (result) {
                is BidNoticeConstructionCapabilityLimitPreparationResult.Success -> {
                    successfulItems += item
                    preparedNotices += item.toPreparedNotice(result.limits)
                }

                is BidNoticeConstructionCapabilityLimitPreparationResult.Failure ->
                    itemFailures +=
                        NaraBidNoticeListParseFailure(
                            itemIndex = item.itemIndex,
                            sourceItemKey = item.sourceItemKey,
                            errorCode = NaraBidNoticeListParseErrorCode.INVALID_CONSTRUCTION_CAPABILITY_LIMIT,
                            errorField = "cnstrtnAbltyEvlAmtList",
                            errorMessage = result.safeMessage,
                            rawItemJson = item.rawItemJson,
                        )
            }
        }
        return PreparedItems(
            parseResult = parseResult.copy(parsedItems = successfulItems, itemFailures = itemFailures),
            preparedNotices = preparedNotices,
        )
    }

    private data class PreparedItems(
        val parseResult: NaraBidNoticeListParseResult,
        val preparedNotices: List<BidNoticeListPreparedNotice>,
    )

    private companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
