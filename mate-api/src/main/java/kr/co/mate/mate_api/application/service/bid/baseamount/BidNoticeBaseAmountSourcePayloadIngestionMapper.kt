package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/** 접수 command의 non-null 업무 유형을 공통 Job 저장 계약에 전달한다. */
fun BidNoticeBaseAmountSourcePayloadIngestCommand.toJobInsertCommand(savedAt: OffsetDateTime): NaraSourcePayloadJobInsertCommand =
    NaraSourcePayloadJobInsertCommand(
        payloadType = NaraSourcePayloadType.BASE_AMOUNT,
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
        businessType = businessType,
        pageNo = pageNo,
        itemCount = payloadJson.calculateItemCount(),
        savedAt = savedAt,
    )

/** 접수 command를 Job과 동일한 업무 유형을 가진 원문 저장 command로 변환한다. */
fun BidNoticeBaseAmountSourcePayloadIngestCommand.toInsertCommand(
    processingJobId: Long,
    savedAt: OffsetDateTime,
): BidNoticeBaseAmountSourcePayloadInsertCommand =
    BidNoticeBaseAmountSourcePayloadInsertCommand(
        processingJobId = processingJobId,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
        sourceOperation = sourceOperation,
        businessType = businessType,
        requestScope = requestScope,
        requestKey = requestKey,
        requestParams = requestParams,
        targetBidNoticeId = targetBidNoticeId,
        requestedBidNtceNo = requestedBidNtceNo,
        requestedBidNtceOrd = requestedBidNtceOrd,
        manualCollectionRequestId = manualCollectionRequestId,
        itemCount = payloadJson.calculateItemCount(),
        payloadJson = payloadJson,
        fetchedAt = fetchedAt,
        savedAt = savedAt,
    )

fun BidNoticeBaseAmountSourcePayloadResult.toIngestResult(
    job: NaraSourcePayloadJobInsertResult,
): BidNoticeBaseAmountSourcePayloadIngestResult =
    BidNoticeBaseAmountSourcePayloadIngestResult(
        sourcePayloadId = id,
        requestKey = job.requestKey,
        status = job.status.toIngestStatus(),
        receivedItemCount = job.itemCount,
        succeededItemCount = job.succeededItemCount,
        failedItemCount = job.failedItemCount,
        excludedItemCount = job.excludedItemCount,
        duplicate = job.duplicate,
    )

private fun JsonNode.calculateItemCount(): Int {
    val items = path("response").path("body").path("items")
    val item = items.path("item")
    return when {
        item.isArray -> item.size()
        item.isObject -> 1
        items.isArray -> items.size()
        else -> 0
    }
}

private fun NaraSourcePayloadJobStatus.toIngestStatus(): NaraSourcePayloadJobStatus =
    when (this) {
        NaraSourcePayloadJobStatus.PROCESSING,
        NaraSourcePayloadJobStatus.RETRY_WAIT,
        -> NaraSourcePayloadJobStatus.RECEIVED

        else -> this
    }
