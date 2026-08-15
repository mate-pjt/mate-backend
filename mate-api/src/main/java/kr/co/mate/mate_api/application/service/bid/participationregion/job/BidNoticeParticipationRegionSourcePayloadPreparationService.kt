package kr.co.mate.mate_api.application.service.bid.participationregion.job

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.participationregion.BidNoticeParticipationRegionMatcher
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseFailure
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParsedItem
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionPayloadParser
import kr.co.mate.mate_api.application.service.bid.participationregion.toNormalizeFailure
import kr.co.mate.mate_api.application.service.bid.participationregion.toNormalizeItem
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.OffsetDateTime

/**
 * 참가가능지역 원문 JSON을 읽어 DB에 저장할 command까지 준비한다.
 *
 * JSON 파싱과 지역 매칭 전체를 긴 transaction으로 묶지 않지만, 범위와 지역을 확인하기 위한 짧은 DB 조회는 수행할 수 있다.
 */
@Service
class BidNoticeParticipationRegionSourcePayloadPreparationService(
    private val collectionRunNoticePort: NaraCollectionRunNoticePort,
    private val payloadParser: NaraBidNoticeParticipationRegionPayloadParser,
    private val regionMatcher: BidNoticeParticipationRegionMatcher,
) {
    /** 저장된 원문을 파싱하고 수집 범위 안의 item만 지역과 매칭한다. */
    fun prepare(
        saved: BidNoticeParticipationRegionSourcePayloadResult,
        preparedAt: OffsetDateTime,
    ): BidNoticeParticipationRegionSourcePayloadPreparedResult {
        val parseResult = payloadParser.parse(saved.payloadJson)

        parseResult.batchFailure?.let { failure ->
            return BidNoticeParticipationRegionSourcePayloadPreparedResult.BatchFailure(
                itemCount = parseResult.itemCount,
                errorMessage = failure.errorMessage,
                processedAt = preparedAt,
            )
        }

        val scoped = filterByCollectionRunScope(saved, parseResult.parsedItems, parseResult.itemFailures)
        return BidNoticeParticipationRegionSourcePayloadPreparedResult.Normalize(
            BidNoticeParticipationRegionNormalizeCommand(
                sourcePayloadId = saved.id,
                parsedItems =
                    scoped.items.map { item ->
                        item.toNormalizeItem(regionMatcher.match(item.rawRegionName, item.regionReferenceDate))
                    },
                itemFailures = scoped.failures.map { failure -> failure.toNormalizeFailure() },
                itemCount = parseResult.itemCount,
                normalizedAt = preparedAt,
            ),
        )
    }

    /** 기간 기준 요청은 현재 수집 실행에 포함된 공고 item만 저장 대상으로 남긴다. */
    private fun filterByCollectionRunScope(
        saved: BidNoticeParticipationRegionSourcePayloadResult,
        parsedItems: List<NaraBidNoticeParticipationRegionParsedItem>,
        itemFailures: List<NaraBidNoticeParticipationRegionParseFailure>,
    ): ScopedParseResult {
        if (saved.requestScope == BidNoticeParticipationRegionRequestScope.BID_NOTICE) {
            return ScopedParseResult(parsedItems, itemFailures)
        }

        val collectionRunId =
            saved.collectionRunId
                ?: throw MateException(
                    GlobalErrorCode.INTERNAL_SERVER_ERROR,
                    "WINDOW 참가가능지역 원문 JSON 저장 데이터에 collectionRunId가 없습니다. id=${saved.id}",
                )
        val noticeKeys = collectionRunNoticePort.findNoticeKeys(collectionRunId)

        return ScopedParseResult(
            items = parsedItems.filter { item -> BidNoticeSourceKey(item.bidNtceNo, item.bidNtceOrd) in noticeKeys },
            failures = itemFailures.filter { failure -> failure.isInScopeOrUnidentifiable(noticeKeys) },
        )
    }

    private fun NaraBidNoticeParticipationRegionParseFailure.isInScopeOrUnidentifiable(noticeKeys: Set<BidNoticeSourceKey>): Boolean {
        val noticeNo = bidNtceNo?.takeIf { it.isNotBlank() } ?: return true
        val noticeOrder = bidNtceOrd?.takeIf { it.isNotBlank() } ?: return true
        return BidNoticeSourceKey(noticeNo, noticeOrder) in noticeKeys
    }

    private data class ScopedParseResult(
        val items: List<NaraBidNoticeParticipationRegionParsedItem>,
        val failures: List<NaraBidNoticeParticipationRegionParseFailure>,
    )
}
