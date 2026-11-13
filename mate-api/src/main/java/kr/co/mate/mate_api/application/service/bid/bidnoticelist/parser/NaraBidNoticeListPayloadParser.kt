package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.application.service.bid.NaraBidNoticeSourceVersionResult
import kr.co.mate.mate_api.application.service.bid.attachment.NaraBidNoticeAttachmentUrlPolicy
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.BUSINESS_TYPE_MISMATCH
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_ATTACHMENT_PAIR
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_ATTACHMENT_URL
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_DATE_TIME
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_ENVELOPE
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_NUMBER
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_SOURCE_VERSION
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.ITEM_NOT_OBJECT
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.MISSING_BID_NOTICE_NO
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.MISSING_BID_NOTICE_ORDER
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.NARA_RESULT_ERROR
import kr.co.mate.mate_api.application.service.bid.selectNaraBidNoticeSourceVersion
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * 나라장터 공고 목록 응답을 저장 가능한 공고와 해당 공고만 제외할 데이터 오류로 나눈다.
 *
 * 이 단계에서는 DB에 저장하지 않으며, 원본 JSON을 해석하고 잘못된 공고 한 건이 나머지 공고 처리를 막지 않게 분리한다.
 */
@Component
class NaraBidNoticeListPayloadParser(
    private val attachmentUrlPolicy: NaraBidNoticeAttachmentUrlPolicy,
    private val metadataNormalizer: NaraBidNoticeListMetadataNormalizer,
    private val displayMetadataNormalizer: NaraBidNoticeListDisplayMetadataNormalizer,
    private val officialMetadataNormalizer: NaraBidNoticeOfficialMetadataNormalizer,
) {
    /**
     * 나라장터 응답을 읽어 공고별 필수 값, 현재 상태와 재공고 이력을 검증하고 정상 공고와 해당 공고만 제외할 오류로 나눈다.
     *
     * @param payloadJson 나라장터 공고 목록 API의 한 page 응답
     * @param expectedBusinessType 현재 수집 작업이 요청한 공사·물품·용역 업무 유형
     * @return 정상화된 공고, 명시적 0건 응답의 빈 목록, 공고별 오류 또는 응답 전체를 처리할 수 없는 오류
     */
    fun parse(
        payloadJson: JsonNode,
        expectedBusinessType: BidType,
    ): NaraBidNoticeListParseResult {
        val response = payloadJson.path(RESPONSE)
        if (!response.isObject) {
            return batchFailure(INVALID_ENVELOPE, RESPONSE, "나라장터 응답 envelope.response가 없습니다.")
        }

        val header = response.path(HEADER)
        if (!header.isObject) {
            return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$HEADER", "나라장터 응답 header가 없습니다.")
        }

        val resultCode = header.path(RESULT_CODE).textOrNull()
        val resultMsg = header.path(RESULT_MSG).textOrNull()
        if (resultCode !in SUCCESS_RESULT_CODES) {
            return batchFailure(
                NARA_RESULT_ERROR,
                "$RESPONSE.$HEADER.$RESULT_CODE",
                "나라장터 응답 resultCode가 정상 코드가 아닙니다. resultCode=${resultCode ?: "null"}, resultMsg=${resultMsg ?: ""}",
            )
        }

        val body = response.path(BODY)
        // 원천 03은 body를 생략할 수 있지만, 응답이 선언한 0건과 실제 행·totalCount가 모순되면 거절한다.
        if (resultCode == "03") {
            return if (isExplicitNoData(body)) {
                parseItems(emptyList(), expectedBusinessType)
            } else {
                batchFailure(INVALID_ENVELOPE, "$RESPONSE.$BODY", "명시적 0건 응답의 본문이 0건 선언과 일치하지 않습니다.")
            }
        }
        if (!body.isObject) {
            return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$BODY", "나라장터 응답 body가 없습니다.")
        }

        val items =
            extractItems(body)
                ?: return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$BODY.$ITEMS", "나라장터 응답 items 구조가 올바르지 않습니다.")

        return parseItems(items, expectedBusinessType)
    }

    /** 원천 03에서만 생략된 body·빈 items를 인정하며 양수 totalCount나 실제 행을 무시하지 않는다. */
    private fun isExplicitNoData(body: JsonNode): Boolean {
        if (body.isMissingNode ||
            body.isNull ||
            (body.isString && body.stringValue().isEmpty()) ||
            (body.isArray && body.size() == 0)
        ) {
            return true
        }
        if (!body.isObject) return false
        val total = body.path("totalCount")
        if (!total.isMissingNode &&
            !total.isNull &&
            total.toString() != "0" &&
            !(total.isString && total.stringValue() == "0")
        ) {
            return false
        }
        val items = body.path(ITEMS)
        if (items.isMissingNode || items.isNull || (items.isString && items.stringValue().isEmpty())) return true
        if (items.isArray) return items.size() == 0
        if (!items.isObject) return false
        if (items.size() == 0) return true
        val item = items.path(ITEM)
        return (item.isArray && item.size() == 0) || (item.isString && item.stringValue().isEmpty())
    }

    private fun parseItems(
        items: List<JsonNode>,
        expectedBusinessType: BidType,
    ): NaraBidNoticeListParseResult {
        val parsedItems = mutableListOf<NaraBidNoticeListParsedItem>()
        val itemFailures = mutableListOf<NaraBidNoticeListParseFailure>()

        items.forEachIndexed { index, item ->
            val itemFailure = validateItem(index, item, expectedBusinessType)
            if (itemFailure != null) {
                itemFailures += itemFailure
            } else {
                val bidNtceNo = item.fieldText(BID_NTCE_NO) ?: ""
                val bidNtceOrd = item.fieldText(BID_NTCE_ORD) ?: ""
                val attachmentResult = parseAttachments(item, bidNtceNo, bidNtceOrd)
                if (attachmentResult.failure != null) {
                    itemFailures +=
                        itemFailure(
                            index,
                            sourceItemKey(bidNtceNo, bidNtceOrd),
                            attachmentResult.failure.errorCode,
                            attachmentResult.failure.errorField,
                            attachmentResult.failure.errorMessage,
                            item,
                        )
                } else {
                    when (val metadata = metadataNormalizer.normalize(item, bidNtceNo, bidNtceOrd)) {
                        is NaraBidNoticeListMetadataNormalizer.Result.Failure ->
                            itemFailures +=
                                itemFailure(
                                    index,
                                    sourceItemKey(bidNtceNo, bidNtceOrd),
                                    metadata.errorCode,
                                    metadata.field,
                                    metadata.message,
                                    item,
                                )

                        is NaraBidNoticeListMetadataNormalizer.Result.Success ->
                            when (
                                val parsed =
                                    parseBusinessItem(
                                        index = index,
                                        item = item,
                                        bidNtceNo = bidNtceNo,
                                        bidNtceOrd = bidNtceOrd,
                                        expectedBusinessType = expectedBusinessType,
                                        metadata = metadata,
                                        attachments = attachmentResult.attachments,
                                    )
                            ) {
                                is ParsedItemResult.Success -> parsedItems += parsed.item
                                is ParsedItemResult.Failure -> itemFailures += parsed.failure
                            }
                    }
                }
            }
        }

        return NaraBidNoticeListParseResult(
            parsedItems = parsedItems,
            itemFailures = itemFailures,
        )
    }

    /** 공고 한 건의 표시·계약·재공고 정보와 기준 시각을 검증해 저장 가능한 공고 또는 해당 공고만 제외할 오류를 만든다. */
    private fun parseBusinessItem(
        index: Int,
        item: JsonNode,
        bidNtceNo: String,
        bidNtceOrd: String,
        expectedBusinessType: BidType,
        metadata: NaraBidNoticeListMetadataNormalizer.Result.Success,
        attachments: List<NaraBidNoticeListParsedAttachment>,
    ): ParsedItemResult {
        // 화면 표시와 계약방법을 검증하고 저장할 기본값·등급·원문을 준비한다.
        val displayMetadata =
            when (val result = displayMetadataNormalizer.normalize(item, expectedBusinessType)) {
                is NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure ->
                    return ParsedItemResult.Failure(
                        itemFailure(
                            index,
                            sourceItemKey(bidNtceNo, bidNtceOrd),
                            result.errorCode,
                            result.field,
                            result.message,
                            item,
                        ),
                    )
                is NaraBidNoticeListDisplayMetadataNormalizer.Result.Success -> result
            }
        // 금액·참가 조건과 재공고 정보도 검증해 이 공고를 저장해도 되는지 확인한다.
        val officialMetadata =
            when (val result = officialMetadataNormalizer.normalize(item, expectedBusinessType)) {
                is NaraBidNoticeOfficialMetadataNormalizer.Result.Failure ->
                    return ParsedItemResult.Failure(
                        itemFailure(
                            index,
                            sourceItemKey(bidNtceNo, bidNtceOrd),
                            if (result.field in OFFICIAL_AMOUNT_FIELDS) {
                                INVALID_NUMBER
                            } else {
                                NaraBidNoticeListParseErrorCode.INVALID_OFFICIAL_DISPLAY_METADATA
                            },
                            result.field,
                            result.message,
                            item,
                        ),
                    )
                is NaraBidNoticeOfficialMetadataNormalizer.Result.Success -> result
            }
        val reannouncementMetadata =
            when (
                val result =
                    NaraBidNoticeReannouncementMetadataNormalizer.normalize(
                        reannouncementYnValue = item.path(REANNOUNCEMENT_YN),
                        noticeKindName = item.fieldText(NTCE_KIND_NM),
                        previousBidNoticeNoValue = item.path(PREVIOUS_BID_NOTICE_NO),
                    )
            ) {
                is NaraBidNoticeReannouncementMetadataNormalizer.Result.Failure ->
                    return ParsedItemResult.Failure(
                        itemFailure(
                            index,
                            sourceItemKey(bidNtceNo, bidNtceOrd),
                            result.errorCode,
                            result.errorField,
                            result.errorMessage,
                            item,
                        ),
                    )
                is NaraBidNoticeReannouncementMetadataNormalizer.Result.Success -> result
            }

        // 저장 최신성 기준과 변경 상태가 유효할 때만 검증된 값들을 한 공고로 조합한다.
        return when (
            val sourceVersion =
                selectNaraBidNoticeSourceVersion(
                    chgDt = item.sourceVersionFieldText(CHG_DT),
                    rgstDt = item.sourceVersionFieldText(RGST_DT),
                )
        ) {
            is NaraBidNoticeSourceVersionResult.Success ->
                when (
                    val changeMetadata =
                        NaraBidNoticeChangeMetadataNormalizer.normalize(
                            noticeKindName = item.fieldText(NTCE_KIND_NM),
                            changedAtText = item.fieldText(CHG_DT),
                            changeReasonText = item.fieldText(CHG_NTCE_RSN),
                            sourceVersionAt = sourceVersion.sourceVersionAt,
                        )
                ) {
                    is NaraBidNoticeChangeMetadataNormalizer.Result.Success ->
                        ParsedItemResult.Success(
                            NaraBidNoticeListParsedItem(
                                itemIndex = index,
                                bidNtceNo = bidNtceNo,
                                bidNtceOrd = bidNtceOrd,
                                bidType = expectedBusinessType,
                                sourceVersionAt = sourceVersion.sourceVersionAt,
                                siteExplanationAt = displayMetadata.siteExplanationAt,
                                siteExplanationSourceYn = displayMetadata.siteExplanationSourceYn,
                                siteExplanationObserved = displayMetadata.siteExplanationObserved,
                                noticeName = displayMetadata.noticeName,
                                noticePublishedAt = displayMetadata.noticePublishedAt,
                                qualificationRegistrationDeadlineAt = displayMetadata.qualificationRegistrationDeadlineAt,
                                contractMethod = displayMetadata.contractMethod,
                                contractMethodGrade = displayMetadata.contractMethodGrade,
                                contractMethodRaw = displayMetadata.contractMethodRaw,
                                successfulBidMethod = displayMetadata.successfulBidMethod,
                                lowerBoundRate = displayMetadata.lowerBoundRate,
                                amountMetadata = officialMetadata.amount,
                                procedureMetadata = officialMetadata.procedure,
                                eligibilityMetadata = officialMetadata.eligibility,
                                jointSupplyMetadata = officialMetadata.jointSupply,
                                status = changeMetadata.status,
                                noticeChangedAt = changeMetadata.noticeChangedAt,
                                changeReason = changeMetadata.changeReason,
                                isReannouncement = reannouncementMetadata.isReannouncement,
                                previousBidNoticeNo = reannouncementMetadata.previousBidNoticeNo,
                                noticeAgencyOfficerName = metadata.noticeAgencyOfficerName,
                                noticeAgencyOfficerPhone = metadata.noticeAgencyOfficerPhone,
                                noticeAgencyOfficerEmail = metadata.noticeAgencyOfficerEmail,
                                demandAgencyOfficerEmail = metadata.demandAgencyOfficerEmail,
                                noticeUrl = metadata.noticeUrl,
                                sourceItemKey = sourceItemKey(bidNtceNo, bidNtceOrd),
                                attachments = attachments,
                                rawItemJson = item,
                            ),
                        )

                    is NaraBidNoticeChangeMetadataNormalizer.Result.Failure ->
                        ParsedItemResult.Failure(
                            itemFailure(
                                index,
                                sourceItemKey(bidNtceNo, bidNtceOrd),
                                changeMetadata.errorCode,
                                changeMetadata.errorField,
                                changeMetadata.errorMessage,
                                item,
                            ),
                        )
                }

            is NaraBidNoticeSourceVersionResult.Failure ->
                ParsedItemResult.Failure(
                    itemFailure(
                        index,
                        sourceItemKey(bidNtceNo, bidNtceOrd),
                        INVALID_SOURCE_VERSION,
                        sourceVersion.field,
                        sourceVersion.message,
                        item,
                    ),
                )
        }
    }

    private fun validateItem(
        index: Int,
        item: JsonNode,
        expectedBusinessType: BidType,
    ): NaraBidNoticeListParseFailure? {
        if (!item.isObject) {
            return itemFailure(index, null, ITEM_NOT_OBJECT, null, "나라장터 item이 JSON 객체가 아닙니다.", item)
        }

        val bidNtceNo = item.fieldText(BID_NTCE_NO)
        val bidNtceOrd = item.fieldText(BID_NTCE_ORD)
        val sourceItemKey = sourceItemKeyOrNull(bidNtceNo, bidNtceOrd)

        if (bidNtceNo.isNullOrBlank()) {
            return itemFailure(index, sourceItemKey, MISSING_BID_NOTICE_NO, BID_NTCE_NO, "공고번호 bidNtceNo가 없습니다.", item)
        }

        if (bidNtceOrd.isNullOrBlank()) {
            return itemFailure(index, sourceItemKey, MISSING_BID_NOTICE_ORDER, BID_NTCE_ORD, "공고차수 bidNtceOrd가 없습니다.", item)
        }

        val sourceBusinessType = item.fieldText(BSNS_DIV_NM)
        if (!sourceBusinessType.isNullOrBlank() && sourceBusinessType != expectedBusinessType.description) {
            return itemFailure(
                index,
                sourceItemKey,
                BUSINESS_TYPE_MISMATCH,
                BSNS_DIV_NM,
                "업무구분이 source operation과 일치하지 않습니다. " +
                    "expected=${expectedBusinessType.description}, actual=$sourceBusinessType",
                item,
            )
        }

        DATE_FIELDS.firstOrNull { field -> !item.hasValidDateTime(field) }?.let { field ->
            return itemFailure(index, sourceItemKey, INVALID_DATE_TIME, field, "날짜 형식이 올바르지 않습니다. field=$field", item)
        }

        NUMBER_FIELDS.firstOrNull { field -> !item.hasValidNumber(field) }?.let { field ->
            return itemFailure(index, sourceItemKey, INVALID_NUMBER, field, "숫자 형식이 올바르지 않습니다. field=$field", item)
        }

        return null
    }

    private fun parseAttachments(
        item: JsonNode,
        bidNtceNo: String,
        bidNtceOrd: String,
    ): AttachmentParseResult {
        val attachments = mutableListOf<NaraBidNoticeListParsedAttachment>()
        for (fileOrder in 1..MAX_ATTACHMENT_COUNT) {
            val fileNameField = "$ATTACHMENT_FILE_NAME_PREFIX$fileOrder"
            val fileUrlField = "$ATTACHMENT_FILE_URL_PREFIX$fileOrder"
            val fileName = item.fieldText(fileNameField)?.trim().orEmpty()
            val fileUrl = item.fieldText(fileUrlField)?.trim().orEmpty()
            if (fileName.isEmpty() && fileUrl.isEmpty()) continue
            if (fileName.isEmpty() || fileUrl.isEmpty()) {
                return AttachmentParseResult.failure(
                    INVALID_ATTACHMENT_PAIR,
                    "$fileNameField,$fileUrlField",
                    "첨부파일명과 URL은 같은 slot에 함께 있어야 합니다. fileOrder=$fileOrder",
                )
            }
            if (fileName.length > MAX_ATTACHMENT_FILE_NAME_LENGTH) {
                return AttachmentParseResult.failure(
                    INVALID_ATTACHMENT_PAIR,
                    fileNameField,
                    "첨부파일명이 허용 길이를 초과합니다. fileOrder=$fileOrder",
                )
            }
            attachmentUrlPolicy.validate(fileUrl, bidNtceNo, bidNtceOrd)?.let { message ->
                return AttachmentParseResult.failure(INVALID_ATTACHMENT_URL, fileUrlField, message)
            }
            attachments += NaraBidNoticeListParsedAttachment(fileOrder, fileName, fileUrl)
        }
        return AttachmentParseResult(attachments = attachments)
    }

    private fun extractItems(body: JsonNode): List<JsonNode>? {
        val items = body.path(ITEMS)
        if (items.isMissingNode || items.isNull) return emptyList()

        val item = items.path(ITEM)
        if (!item.isMissingNode && !item.isNull) {
            return when {
                item.isArray -> item.toList()
                item.isObject -> listOf(item)
                else -> null
            }
        }

        return when {
            items.isArray -> items.toList()
            items.isObject -> emptyList()
            else -> null
        }
    }

    private fun JsonNode.hasValidDateTime(fieldName: String): Boolean {
        val value = fieldText(fieldName) ?: return true
        if (value.isBlank()) return true

        return try {
            LocalDateTime.parse(value, NARA_DATE_FORMATTER)
            true
        } catch (exception: DateTimeParseException) {
            false
        }
    }

    private fun JsonNode.hasValidNumber(fieldName: String): Boolean {
        val value = path(fieldName)
        if (value.isMissingNode || value.isNull) return true
        if (value.isIntegralNumber) return true

        val text = value.textOrNull() ?: return false
        if (text.isBlank()) return true

        return text.all { it.isDigit() }
    }

    private fun JsonNode.fieldText(fieldName: String): String? = path(fieldName).textOrNull()

    /** nonblank 비문자 값도 invalid 원천 버전으로 전달해 rgstDt fallback을 막는다. */
    private fun JsonNode.sourceVersionFieldText(fieldName: String): String? {
        val value = path(fieldName)
        return when {
            value.isMissingNode || value.isNull -> null
            value.isString -> value.stringValue()
            else -> value.toString()
        }
    }

    private fun JsonNode.textOrNull(): String? =
        when {
            isMissingNode || isNull -> null
            isString -> stringValue()
            isNumber -> numberValue().toString()
            else -> null
        }

    private fun itemFailure(
        itemIndex: Int,
        sourceItemKey: String?,
        errorCode: NaraBidNoticeListParseErrorCode,
        errorField: String?,
        errorMessage: String,
        rawItemJson: JsonNode,
    ): NaraBidNoticeListParseFailure =
        NaraBidNoticeListParseFailure(
            itemIndex = itemIndex,
            sourceItemKey = sourceItemKey,
            errorCode = errorCode,
            errorField = errorField,
            errorMessage = errorMessage,
            rawItemJson = rawItemJson,
        )

    private fun batchFailure(
        errorCode: NaraBidNoticeListParseErrorCode,
        errorField: String?,
        errorMessage: String,
    ): NaraBidNoticeListParseResult =
        NaraBidNoticeListParseResult.batchFailure(
            NaraBidNoticeListBatchFailure(
                errorCode = errorCode,
                errorField = errorField,
                errorMessage = errorMessage,
            ),
        )

    private fun sourceItemKey(
        bidNtceNo: String,
        bidNtceOrd: String,
    ): String = "$bidNtceNo:$bidNtceOrd"

    private fun sourceItemKeyOrNull(
        bidNtceNo: String?,
        bidNtceOrd: String?,
    ): String? =
        if (bidNtceNo.isNullOrBlank() || bidNtceOrd.isNullOrBlank()) {
            null
        } else {
            sourceItemKey(bidNtceNo, bidNtceOrd)
        }

    private companion object {
        private const val RESPONSE = "response"
        private const val HEADER = "header"
        private const val BODY = "body"
        private const val ITEMS = "items"
        private const val ITEM = "item"
        private const val RESULT_CODE = "resultCode"
        private const val RESULT_MSG = "resultMsg"
        private const val BID_NTCE_NO = "bidNtceNo"
        private const val BID_NTCE_ORD = "bidNtceOrd"
        private const val BSNS_DIV_NM = "bsnsDivNm"
        private const val NTCE_KIND_NM = "ntceKindNm"
        private const val REANNOUNCEMENT_YN = "reNtceYn"
        private const val PREVIOUS_BID_NOTICE_NO = "befBidBbancNo"
        private const val CHG_DT = "chgDt"
        private const val CHG_NTCE_RSN = "chgNtceRsn"
        private const val RGST_DT = "rgstDt"
        private const val ATTACHMENT_FILE_NAME_PREFIX = "ntceSpecFileNm"
        private const val ATTACHMENT_FILE_URL_PREFIX = "ntceSpecDocUrl"
        private const val MAX_ATTACHMENT_COUNT = 10
        private const val MAX_ATTACHMENT_FILE_NAME_LENGTH = 400

        private val SUCCESS_RESULT_CODES = setOf("00", "03")
        private val NARA_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val DATE_FIELDS = listOf("bidBeginDt", "bidClseDt", "opengDt")
        private val NUMBER_FIELDS = emptyList<String>()
        private val OFFICIAL_AMOUNT_FIELDS = setOf("bdgtAmt", "asignBdgtAmt", "presmptPrce", "VAT")
    }

    private data class AttachmentParseResult(
        val attachments: List<NaraBidNoticeListParsedAttachment> = emptyList(),
        val failure: AttachmentFailure? = null,
    ) {
        companion object {
            fun failure(
                errorCode: NaraBidNoticeListParseErrorCode,
                errorField: String,
                errorMessage: String,
            ) = AttachmentParseResult(failure = AttachmentFailure(errorCode, errorField, errorMessage))
        }
    }

    private data class AttachmentFailure(
        val errorCode: NaraBidNoticeListParseErrorCode,
        val errorField: String,
        val errorMessage: String,
    )

    private sealed interface ParsedItemResult {
        data class Success(
            val item: NaraBidNoticeListParsedItem,
        ) : ParsedItemResult

        data class Failure(
            val failure: NaraBidNoticeListParseFailure,
        ) : ParsedItemResult
    }
}
