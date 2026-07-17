package kr.co.mate.mate_api.application.service.bid.licenselimit.job

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParseFailure
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParsedItem
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitPayloadParser
import kr.co.mate.mate_api.application.service.bid.licenselimit.toNormalizeFailure
import kr.co.mate.mate_api.application.service.bid.licenselimit.toNormalizeItem
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.springframework.stereotype.Service
import java.time.OffsetDateTime

/** 면허제한 원문을 파싱하고 현재 Collection Run 범위의 저장 command로 준비한다. */
@Service
class BidNoticeLicenseLimitSourcePayloadPreparationService(
    private val collectionRunNoticePort: NaraCollectionRunNoticePort,
    private val payloadParser: NaraBidNoticeLicenseLimitPayloadParser,
) {
    fun prepare(
        saved: BidNoticeLicenseLimitSourcePayloadResult,
        preparedAt: OffsetDateTime,
    ): BidNoticeLicenseLimitSourcePayloadPreparedResult {
        val parseResult = payloadParser.parse(saved.payloadJson)
        parseResult.batchFailure?.let { failure ->
            return BidNoticeLicenseLimitSourcePayloadPreparedResult.BatchFailure(
                itemCount = saved.itemCount,
                errorMessage =
                    (
                        "batchFailure code=${failure.errorCode.name}, " +
                            "field=${failure.errorField ?: ""}, message=${failure.errorMessage}"
                    ).take(MAX_ERROR_MESSAGE_LENGTH),
                processedAt = preparedAt,
            )
        }

        if (parseResult.itemCount != saved.itemCount) {
            throw NaraSourcePayloadJobPermanentException(
                "면허제한 원문 item 수와 파싱 결과 건수가 일치하지 않습니다. " +
                    "sourcePayloadId=${saved.id}, itemCount=${saved.itemCount}, parsedItemCount=${parseResult.itemCount}",
            )
        }

        val scoped = filterByCollectionRunScope(saved, parseResult.parsedItems, parseResult.itemFailures)
        return BidNoticeLicenseLimitSourcePayloadPreparedResult.Normalize(
            command =
                BidNoticeLicenseLimitNormalizeCommand(
                    sourcePayloadId = saved.id,
                    parsedItems = scoped.items.map { it.toNormalizeItem() },
                    itemFailures = scoped.failures.map { it.toNormalizeFailure() },
                    itemCount = saved.itemCount,
                    normalizedAt = preparedAt,
                ),
            requestScope = saved.requestScope,
        )
    }

    private fun filterByCollectionRunScope(
        saved: BidNoticeLicenseLimitSourcePayloadResult,
        parsedItems: List<NaraBidNoticeLicenseLimitParsedItem>,
        itemFailures: List<NaraBidNoticeLicenseLimitParseFailure>,
    ): ScopedParseResult {
        if (saved.requestScope == BidNoticeLicenseLimitRequestScope.BID_NOTICE) {
            return ScopedParseResult(parsedItems, itemFailures)
        }
        if (saved.collectionOperation != NaraCollectionRunOperation.LICENSE_LIMIT) {
            throw NaraSourcePayloadJobPermanentException(
                "WINDOW 면허제한 원문의 수집 작업 이름이 올바르지 않습니다. sourcePayloadId=${saved.id}",
            )
        }
        val collectionRunId =
            saved.collectionRunId
                ?: throw NaraSourcePayloadJobPermanentException(
                    "WINDOW 면허제한 원문에 collectionRunId가 없습니다. sourcePayloadId=${saved.id}",
                )
        val noticeKeys = collectionRunNoticePort.findNoticeKeys(collectionRunId)
        return ScopedParseResult(
            items = parsedItems.filter { BidNoticeSourceKey(it.bidNtceNo, it.bidNtceOrd) in noticeKeys },
            failures = itemFailures.filter { it.isInScopeOrUnidentifiable(noticeKeys) },
        )
    }

    private fun NaraBidNoticeLicenseLimitParseFailure.isInScopeOrUnidentifiable(noticeKeys: Set<BidNoticeSourceKey>): Boolean {
        val noticeNo = bidNtceNo?.takeIf { it.isNotBlank() } ?: return true
        val noticeOrder = bidNtceOrd?.takeIf { it.isNotBlank() } ?: return true
        return BidNoticeSourceKey(noticeNo, noticeOrder) in noticeKeys
    }

    private data class ScopedParseResult(
        val items: List<NaraBidNoticeLicenseLimitParsedItem>,
        val failures: List<NaraBidNoticeLicenseLimitParseFailure>,
    )

    private companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
