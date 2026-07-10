package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseFailure
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParsedItem
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * 참가가능지역 원문 JSON ingest 흐름에서 사용하는 값 변환 함수 모음이다.
 */
fun BidNoticeParticipationRegionSourcePayloadIngestCommand.toInsertCommand(
    savedAt: OffsetDateTime,
    zoneId: ZoneId,
): BidNoticeParticipationRegionSourcePayloadInsertCommand =
    BidNoticeParticipationRegionSourcePayloadInsertCommand(
        source = source,
        operation = operation,
        requestKey = requestKey,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        requestParams = requestParams,
        payloadJson = payloadJson,
        fetchedAt = fetchedAt.toApplicationOffsetDateTime(zoneId),
        itemCount = payloadJson.calculateParticipationRegionItemCount(),
        savedAt = savedAt,
        requestScope = requestScope,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
    )

/**
 * 저장된 원문 JSON 저장 데이터 결과를 controller로 반환할 application result로 변환한다.
 */
fun BidNoticeParticipationRegionSourcePayloadResult.toIngestResult(
    duplicate: Boolean = this.duplicate,
): BidNoticeParticipationRegionSourcePayloadIngestResult =
    BidNoticeParticipationRegionSourcePayloadIngestResult(
        sourcePayloadId = id,
        requestKey = requestKey,
        status = status,
        receivedItemCount = itemCount,
        succeededItemCount = succeededItemCount,
        failedItemCount = failedItemCount,
        duplicate = duplicate,
    )

/**
 * parser가 읽은 참가가능지역 item과 지역명 매칭 결과를 persistence 정규화 command item으로 변환한다.
 */
fun NaraBidNoticeParticipationRegionParsedItem.toNormalizeItem(
    matchResult: BidNoticeParticipationRegionMatchResult,
): BidNoticeParticipationRegionNormalizeItem =
    BidNoticeParticipationRegionNormalizeItem(
        itemIndex = itemIndex,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        sourceItemKey = sourceItemKey,
        limitSequenceNo = limitSequenceNo,
        rawRegionName = matchResult.rawRegionName,
        normalizedRegionName = matchResult.normalizedRegionName,
        regionId = matchResult.regionId,
        mappingStatus = matchResult.mappingStatus,
        rawItemJson = rawItemJson,
    )

/**
 * parser가 발견한 item 실패를 persistence 실패 저장 command 값으로 변환한다.
 */
fun NaraBidNoticeParticipationRegionParseFailure.toNormalizeFailure(): BidNoticeParticipationRegionNormalizeFailure =
    BidNoticeParticipationRegionNormalizeFailure(
        itemIndex = itemIndex,
        sourceItemKey = sourceItemKey,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        rawRegionName = rawRegionName,
        errorCode = errorCode.name,
        errorField = errorField,
        errorMessage = errorMessage,
        rawItemJson = rawItemJson,
    )

/**
 * 나라장터 참가가능지역 API 원문에서 item 개수만 계산한다.
 */
private fun JsonNode.calculateParticipationRegionItemCount(): Int {
    val items =
        path("response")
            .path("body")
            .path("items")
    val item = items.path("item")

    return when {
        item.isArray -> item.size()
        item.isObject -> 1
        items.isArray -> items.size()
        else -> 0
    }
}

/**
 * OffsetDateTime의 실제 순간을 유지한 채 애플리케이션 표준 시간대 기준 OffsetDateTime으로 변환한다.
 */
private fun OffsetDateTime.toApplicationOffsetDateTime(zoneId: ZoneId): OffsetDateTime = atZoneSameInstant(zoneId).toOffsetDateTime()
