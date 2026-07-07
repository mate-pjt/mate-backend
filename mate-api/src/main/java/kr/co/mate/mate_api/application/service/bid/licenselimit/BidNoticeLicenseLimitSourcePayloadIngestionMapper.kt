package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryCandidate
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParseFailure
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParsedItem
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.ParsedIndustryCandidate
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * 면허제한 원문 ingest 흐름에서 사용하는 값 변환 함수 모음이다.
 *
 * service는 저장과 정규화 순서만 읽히게 두고, command/result 사이의 값 이동은 이 파일에서 담당한다.
 */
fun BidNoticeLicenseLimitSourcePayloadIngestCommand.toInsertCommand(
    savedAt: OffsetDateTime,
    zoneId: ZoneId,
): BidNoticeLicenseLimitSourcePayloadInsertCommand =
    BidNoticeLicenseLimitSourcePayloadInsertCommand(
        source = source,
        operation = operation,
        requestKey = requestKey,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        requestParams = requestParams,
        payloadJson = payloadJson,
        fetchedAt = fetchedAt.toApplicationOffsetDateTime(zoneId),
        itemCount = payloadJson.calculateLicenseLimitItemCount(),
        savedAt = savedAt,
        requestScope = requestScope,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
    )

/**
 * 저장된 원문 JSON 저장 데이터 결과를 controller로 반환할 application result로 변환한다.
 */
fun BidNoticeLicenseLimitSourcePayloadResult.toIngestResult(
    duplicate: Boolean = this.duplicate,
): BidNoticeLicenseLimitSourcePayloadIngestResult =
    BidNoticeLicenseLimitSourcePayloadIngestResult(
        sourcePayloadId = id,
        requestKey = requestKey,
        status = status,
        receivedItemCount = itemCount,
        succeededItemCount = succeededItemCount,
        failedItemCount = failedItemCount,
        normalizedGroupCount = 0,
        normalizedRequirementCount = 0,
        normalizedAllowedIndustryCount = 0,
        indexedIndustryCount = 0,
        duplicate = duplicate,
    )

/**
 * 정규화 저장 결과를 controller로 반환할 application result로 변환한다.
 */
fun BidNoticeLicenseLimitNormalizeResult.toIngestResult(duplicate: Boolean): BidNoticeLicenseLimitSourcePayloadIngestResult =
    BidNoticeLicenseLimitSourcePayloadIngestResult(
        sourcePayloadId = sourcePayloadId,
        requestKey = requestKey,
        status = status,
        receivedItemCount = itemCount,
        succeededItemCount = succeededItemCount,
        failedItemCount = failedItemCount,
        normalizedGroupCount = normalizedGroupCount,
        normalizedRequirementCount = normalizedRequirementCount,
        normalizedAllowedIndustryCount = normalizedAllowedIndustryCount,
        indexedIndustryCount = indexedIndustryCount,
        duplicate = duplicate,
    )

/**
 * parser가 읽은 면허제한 item을 persistence 정규화 command item으로 변환한다.
 */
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

/**
 * parser가 발견한 item 실패를 persistence 실패 저장 command 값으로 변환한다.
 */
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

/**
 * 나라장터 면허제한 API 원문에서 item 개수만 계산한다.
 *
 * 실제 item 의미 해석은 parser가 담당하고, 이 함수는 snapshot metadata용 count만 계산한다.
 */
private fun JsonNode.calculateLicenseLimitItemCount(): Int {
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
