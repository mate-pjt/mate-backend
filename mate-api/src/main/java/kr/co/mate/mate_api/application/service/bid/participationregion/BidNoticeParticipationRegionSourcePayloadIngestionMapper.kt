package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseFailure
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParsedItem
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * 참가가능지역 원문 JSON ingest 흐름에서 사용하는 값 변환 함수 모음이다.
 */
fun BidNoticeParticipationRegionSourcePayloadIngestCommand.toInsertCommand(
    processingJobId: Long,
    savedAt: OffsetDateTime,
    zoneId: ZoneId,
): BidNoticeParticipationRegionSourcePayloadInsertCommand =
    BidNoticeParticipationRegionSourcePayloadInsertCommand(
        processingJobId = processingJobId,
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
 * 참가가능지역 접수 command에서 멱등성의 주인인 공통 처리 Job 저장 값을 만든다.
 */
fun BidNoticeParticipationRegionSourcePayloadIngestCommand.toJobInsertCommand(savedAt: OffsetDateTime): NaraSourcePayloadJobInsertCommand =
    NaraSourcePayloadJobInsertCommand(
        payloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
        pageNo = positivePageNoOrNull(),
        itemCount = payloadJson.calculateParticipationRegionItemCount(),
        savedAt = savedAt,
    )

/** requestParams의 pageNo가 양의 정수 또는 양의 정수 문자열이면 반환한다. */
fun BidNoticeParticipationRegionSourcePayloadIngestCommand.positivePageNoOrNull(): Int? {
    val pageNo = requestParams.path("pageNo")
    val pageNoText =
        when {
            pageNo.isString -> pageNo.stringValue()
            pageNo.isIntegralNumber -> pageNo.toString()
            else -> return null
        }
    return pageNoText.takeIf(POSITIVE_PAGE_NO_PATTERN::matches)?.toInt()
}

private val POSITIVE_PAGE_NO_PATTERN = Regex("[1-9][0-9]{0,8}")

/**
 * 저장된 원문 JSON 저장 데이터 결과를 controller로 반환할 application result로 변환한다.
 */
fun BidNoticeParticipationRegionSourcePayloadResult.toIngestResult(
    job: NaraSourcePayloadJobInsertResult,
): BidNoticeParticipationRegionSourcePayloadIngestResult =
    BidNoticeParticipationRegionSourcePayloadIngestResult(
        sourcePayloadId = id,
        requestKey = job.requestKey,
        status = job.status.toIngestResponseStatus(),
        receivedItemCount = job.itemCount,
        succeededItemCount = job.succeededItemCount,
        failedItemCount = job.failedItemCount,
        duplicate = job.duplicate,
    )

/**
 * 내부 Job의 선점·재시도 상태는 기존 API 계약에서 모두 "접수 후 처리 중"인 RECEIVED로 표현한다.
 */
private fun NaraSourcePayloadJobStatus.toIngestResponseStatus(): BidNoticeParticipationRegionSourcePayloadStatus =
    when (this) {
        NaraSourcePayloadJobStatus.RECEIVED,
        NaraSourcePayloadJobStatus.PROCESSING,
        NaraSourcePayloadJobStatus.RETRY_WAIT,
        -> BidNoticeParticipationRegionSourcePayloadStatus.RECEIVED

        NaraSourcePayloadJobStatus.PROCESSED -> BidNoticeParticipationRegionSourcePayloadStatus.PROCESSED
        NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED -> BidNoticeParticipationRegionSourcePayloadStatus.PARTIALLY_PROCESSED
        NaraSourcePayloadJobStatus.FAILED -> BidNoticeParticipationRegionSourcePayloadStatus.FAILED
    }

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
