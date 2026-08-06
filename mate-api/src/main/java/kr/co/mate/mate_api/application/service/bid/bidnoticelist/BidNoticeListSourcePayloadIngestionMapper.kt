package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime
import java.time.ZoneId

/** 공고 목록 원문 접수 command를 공통 Job 저장 값으로 변환한다. */
fun BidNoticeListSourcePayloadIngestCommand.toJobInsertCommand(
    itemCount: Int,
    savedAt: OffsetDateTime,
    queryType: NaraBidNoticeQueryType,
): NaraSourcePayloadJobInsertCommand =
    NaraSourcePayloadJobInsertCommand(
        payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
        queryType = queryType,
        pageNo = positivePageNoOrNull(),
        itemCount = itemCount,
        savedAt = savedAt,
        businessType = operation.bidType,
    )

/** 나라장터 공식 조회 구분값을 내부 Job 조회 기준으로 변환한다. */
fun BidNoticeListSourcePayloadIngestCommand.queryType(): NaraBidNoticeQueryType {
    val inqryDiv = requestParams.path("inqryDiv")
    val value =
        when {
            inqryDiv.isString -> inqryDiv.stringValue()
            inqryDiv.isIntegralNumber -> inqryDiv.toString()
            else -> null
        }
    return value
        ?.takeIf(OFFICIAL_QUERY_TYPE_PATTERN::matches)
        ?.let(NaraBidNoticeQueryType::fromInqryDiv)
        ?: throw MateException(
            GlobalErrorCode.INVALID_INPUT_VALUE,
            "공고 목록 원문 JSON의 inqryDiv는 1, 2, 3 중 하나여야 합니다.",
        )
}

/** 공고 목록 원문 접수 command를 공통 Job과 연결된 원문 저장 값으로 변환한다. */
fun BidNoticeListSourcePayloadIngestCommand.toInsertCommand(
    processingJobId: Long,
    itemCount: Int,
    savedAt: OffsetDateTime,
    zoneId: ZoneId,
): BidNoticeListSourcePayloadInsertCommand =
    BidNoticeListSourcePayloadInsertCommand(
        processingJobId = processingJobId,
        source = source,
        operation = operation,
        collectionMode = collectionMode,
        requestKey = requestKey,
        requestParams = requestParams,
        payloadJson = payloadJson,
        fetchedAt = fetchedAt.atZoneSameInstant(zoneId).toOffsetDateTime(),
        itemCount = itemCount,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
        savedAt = savedAt,
    )

/** requestParams의 pageNo가 양의 정수 또는 양의 정수 문자열이면 반환한다. */
fun BidNoticeListSourcePayloadIngestCommand.positivePageNoOrNull(): Int? {
    val pageNo = requestParams.path("pageNo")
    val pageNoText =
        when {
            pageNo.isString -> pageNo.stringValue()
            pageNo.isIntegralNumber -> pageNo.toString()
            else -> return null
        }
    return pageNoText.takeIf(POSITIVE_PAGE_NO_PATTERN::matches)?.toInt()
}

/** 원문 JSON의 item 모양을 해석하지 않고 전달받은 item 개수만 계산한다. */
fun BidNoticeListSourcePayloadIngestCommand.calculateItemCount(): Int {
    val items = payloadJson.path("response").path("body").path("items")
    val item = items.path("item")
    return when {
        item.isArray -> item.size()
        item.isObject -> 1
        items.isArray -> items.size()
        else -> 0
    }
}

/** 저장된 원문 ID와 공통 Job 상태를 기존 HTTP 응답 계약으로 변환한다. */
fun BidNoticeListSourcePayloadResult.toIngestResult(job: NaraSourcePayloadJobInsertResult): BidNoticeListSourcePayloadIngestResult =
    BidNoticeListSourcePayloadIngestResult(
        id = id,
        requestKey = job.requestKey,
        status = job.status,
        duplicate = job.duplicate,
    )

private val POSITIVE_PAGE_NO_PATTERN = Regex("[1-9][0-9]{0,8}")
private val OFFICIAL_QUERY_TYPE_PATTERN = Regex("[1-3]")
