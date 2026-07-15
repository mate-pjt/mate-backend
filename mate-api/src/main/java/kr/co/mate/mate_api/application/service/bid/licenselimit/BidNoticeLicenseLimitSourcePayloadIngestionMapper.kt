package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryCandidate
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParseFailure
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParsedItem
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.ParsedIndustryCandidate
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime
import java.time.ZoneId

fun BidNoticeLicenseLimitSourcePayloadIngestCommand.toInsertCommand(
    processingJobId: Long,
    savedAt: OffsetDateTime,
    zoneId: ZoneId,
): BidNoticeLicenseLimitSourcePayloadInsertCommand =
    BidNoticeLicenseLimitSourcePayloadInsertCommand(
        processingJobId = processingJobId,
        source = source,
        operation = operation,
        requestKey = requestKey,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        requestParams = requestParams,
        payloadJson = payloadJson,
        fetchedAt = fetchedAt.atZoneSameInstant(zoneId).toOffsetDateTime(),
        itemCount = payloadJson.calculateLicenseLimitItemCount(),
        savedAt = savedAt,
        requestScope = requestScope,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
    )

fun BidNoticeLicenseLimitSourcePayloadIngestCommand.toJobInsertCommand(savedAt: OffsetDateTime): NaraSourcePayloadJobInsertCommand =
    NaraSourcePayloadJobInsertCommand(
        payloadType = NaraSourcePayloadType.LICENSE_LIMIT,
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
        pageNo = positivePageNoOrNull(),
        itemCount = payloadJson.calculateLicenseLimitItemCount(),
        savedAt = savedAt,
    )

fun BidNoticeLicenseLimitSourcePayloadIngestCommand.positivePageNoOrNull(): Int? {
    val pageNo = requestParams.path("pageNo")
    val pageNoText =
        when {
            pageNo.isString -> pageNo.stringValue()
            pageNo.isIntegralNumber -> pageNo.toString()
            else -> return null
        }
    return pageNoText.takeIf(POSITIVE_PAGE_NO_PATTERN::matches)?.toInt()
}

fun BidNoticeLicenseLimitSourcePayloadResult.toIngestResult(
    job: NaraSourcePayloadJobInsertResult,
): BidNoticeLicenseLimitSourcePayloadIngestResult =
    BidNoticeLicenseLimitSourcePayloadIngestResult(
        sourcePayloadId = id,
        requestKey = job.requestKey,
        status = job.status.toIngestResponseStatus(),
        receivedItemCount = job.itemCount,
        succeededItemCount = job.succeededItemCount,
        failedItemCount = job.failedItemCount,
        duplicate = job.duplicate,
    )

private fun NaraSourcePayloadJobStatus.toIngestResponseStatus(): NaraSourcePayloadJobStatus =
    when (this) {
        NaraSourcePayloadJobStatus.PROCESSING,
        NaraSourcePayloadJobStatus.RETRY_WAIT,
        -> NaraSourcePayloadJobStatus.RECEIVED

        else -> this
    }

fun NaraBidNoticeLicenseLimitParsedItem.toNormalizeItem(): BidNoticeLicenseLimitNormalizeItem =
    BidNoticeLicenseLimitNormalizeItem(
        itemIndex = itemIndex,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        sourceItemKey = sourceItemKey,
        groupNo = groupNo,
        sequenceNo = sequenceNo,
        requiredLicense = requiredLicense?.toIndustryCandidateCommand(),
        allowedIndustries = allowedIndustries.map { it.toIndustryCandidateCommand() },
        majorFieldRaw = majorFieldRaw,
        rawLicenseName = rawLicenseName,
        rawItemJson = rawItemJson,
    )

fun NaraBidNoticeLicenseLimitParseFailure.toNormalizeFailure(): BidNoticeLicenseLimitNormalizeFailure =
    BidNoticeLicenseLimitNormalizeFailure(
        itemIndex = itemIndex,
        sourceItemKey = sourceItemKey,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        errorCode = errorCode.name,
        errorField = errorField,
        errorMessage = errorMessage,
        rawItemJson = rawItemJson,
    )

private fun ParsedIndustryCandidate.toIndustryCandidateCommand(): BidNoticeLicenseLimitIndustryCandidate =
    BidNoticeLicenseLimitIndustryCandidate(
        rawText = rawText,
        name = name,
        code = code,
    )

private fun JsonNode.calculateLicenseLimitItemCount(): Int {
    val items = path("response").path("body").path("items")
    val item = items.path("item")
    return when {
        item.isArray -> item.size()
        item.isObject -> 1
        items.isArray -> items.size()
        else -> 0
    }
}

private val POSITIVE_PAGE_NO_PATTERN = Regex("[1-9][0-9]{0,8}")
