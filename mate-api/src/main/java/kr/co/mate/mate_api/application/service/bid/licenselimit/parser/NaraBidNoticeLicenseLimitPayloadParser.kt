package kr.co.mate.mate_api.application.service.bid.licenselimit.parser

import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParseErrorCode.INVALID_ENVELOPE
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParseErrorCode.INVALID_GROUP_NO
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParseErrorCode.INVALID_SEQUENCE_NO
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParseErrorCode.ITEM_NOT_OBJECT
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParseErrorCode.MISSING_BID_NOTICE_NO
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParseErrorCode.MISSING_BID_NOTICE_ORDER
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitParseErrorCode.NARA_RESULT_ERROR
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/**
 * 나라장터 면허제한 source payload를 정규화 전 중간 모델로 파싱한다.
 *
 * 이 parser는 DB 저장이나 업종 마스터 매핑을 하지 않는다.
 * 원본 JSON 구조 확인, 제한그룹/제한순번 해석, 업종 후보 문자열 분리만 담당한다.
 */
@Component
class NaraBidNoticeLicenseLimitPayloadParser {
    /**
     * 나라장터 응답 envelope를 확인하고 면허제한 item 목록을 파싱한다.
     */
    fun parse(payloadJson: JsonNode): NaraBidNoticeLicenseLimitParseResult {
        val response = payloadJson.path(RESPONSE)
        if (!response.isObject) {
            return batchFailure(INVALID_ENVELOPE, RESPONSE, "나라장터 면허제한 응답 envelope.response가 없습니다.")
        }

        val header = response.path(HEADER)
        if (!header.isObject) {
            return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$HEADER", "나라장터 면허제한 응답 header가 없습니다.")
        }

        val resultCode = header.path(RESULT_CODE).textOrNull()
        val resultMsg = header.path(RESULT_MSG).textOrNull()
        if (resultCode !in SUCCESS_RESULT_CODES) {
            return batchFailure(
                NARA_RESULT_ERROR,
                "$RESPONSE.$HEADER.$RESULT_CODE",
                "나라장터 면허제한 응답 resultCode가 정상 코드가 아닙니다. resultCode=${resultCode ?: "null"}, resultMsg=${resultMsg ?: ""}",
            )
        }

        val body = response.path(BODY)
        if (!body.isObject) {
            return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$BODY", "나라장터 면허제한 응답 body가 없습니다.")
        }

        val items =
            extractItems(body)
                ?: return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$BODY.$ITEMS", "나라장터 면허제한 응답 items 구조가 올바르지 않습니다.")

        return parseItems(items)
    }

    private fun parseItems(items: List<JsonNode>): NaraBidNoticeLicenseLimitParseResult {
        val parsedItems = mutableListOf<NaraBidNoticeLicenseLimitParsedItem>()
        val itemFailures = mutableListOf<NaraBidNoticeLicenseLimitParseFailure>()

        items.forEachIndexed { index, item ->
            val itemFailure = validateItem(index, item)
            if (itemFailure != null) {
                itemFailures += itemFailure
            } else {
                parsedItems += item.toParsedItem(index)
            }
        }

        return NaraBidNoticeLicenseLimitParseResult(
            parsedItems = parsedItems,
            itemFailures = itemFailures,
            batchFailure = null,
        )
    }

    private fun validateItem(
        index: Int,
        item: JsonNode,
    ): NaraBidNoticeLicenseLimitParseFailure? {
        if (!item.isObject) {
            return itemFailure(index, null, null, null, ITEM_NOT_OBJECT, null, "나라장터 면허제한 item이 JSON 객체가 아닙니다.", item)
        }

        val bidNtceNo = item.fieldText(BID_NTCE_NO)
        val bidNtceOrd = item.fieldText(BID_NTCE_ORD)
        val sourceItemKey = sourceItemKeyOrNull(bidNtceNo, bidNtceOrd, item.fieldText(LIMIT_GROUP_NO), item.fieldText(LIMIT_SEQUENCE_NO))

        if (bidNtceNo.isNullOrBlank()) {
            return itemFailure(
                index,
                sourceItemKey,
                bidNtceNo,
                bidNtceOrd,
                MISSING_BID_NOTICE_NO,
                BID_NTCE_NO,
                "공고번호 bidNtceNo가 없습니다.",
                item,
            )
        }

        if (bidNtceOrd.isNullOrBlank()) {
            return itemFailure(
                index,
                sourceItemKey,
                bidNtceNo,
                bidNtceOrd,
                MISSING_BID_NOTICE_ORDER,
                BID_NTCE_ORD,
                "공고차수 bidNtceOrd가 없습니다.",
                item,
            )
        }

        if (item.fieldText(LIMIT_GROUP_NO).toPositiveIntOrNull() == null) {
            return itemFailure(
                index,
                sourceItemKey,
                bidNtceNo,
                bidNtceOrd,
                INVALID_GROUP_NO,
                LIMIT_GROUP_NO,
                "제한그룹번호 lmtGrpNo가 올바르지 않습니다.",
                item,
            )
        }

        if (item.fieldText(LIMIT_SEQUENCE_NO).toPositiveIntOrNull() == null) {
            return itemFailure(
                index,
                sourceItemKey,
                bidNtceNo,
                bidNtceOrd,
                INVALID_SEQUENCE_NO,
                LIMIT_SEQUENCE_NO,
                "제한순번 lmtSno가 올바르지 않습니다.",
                item,
            )
        }

        return null
    }

    private fun JsonNode.toParsedItem(index: Int): NaraBidNoticeLicenseLimitParsedItem {
        val bidNtceNo = fieldText(BID_NTCE_NO) ?: ""
        val bidNtceOrd = fieldText(BID_NTCE_ORD) ?: ""
        val groupNo = fieldText(LIMIT_GROUP_NO).toPositiveIntOrNull() ?: 0
        val sequenceNo = fieldText(LIMIT_SEQUENCE_NO).toPositiveIntOrNull() ?: 0
        val rawLicenseName = fieldText(LICENSE_LIMIT_NAME).normalizeBlank()
        val rawAllowedIndustryList = fieldText(ALLOWED_INDUSTRY_LIST).normalizeBlank()

        return NaraBidNoticeLicenseLimitParsedItem(
            itemIndex = index,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            sourceItemKey = sourceItemKey(bidNtceNo, bidNtceOrd, groupNo.toString(), sequenceNo.toString()),
            groupNo = groupNo,
            sequenceNo = sequenceNo,
            requiredLicense = rawLicenseName?.toIndustryCandidate(),
            allowedIndustries = rawAllowedIndustryList.parseAllowedIndustryCandidates(),
            majorFieldRaw = fieldText(MAJOR_FIELD_LIST).normalizeBlank(),
            rawLicenseName = rawLicenseName,
            rawAllowedIndustryList = rawAllowedIndustryList,
            rawItemJson = this,
        )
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

    private fun String?.parseAllowedIndustryCandidates(): List<ParsedIndustryCandidate> =
        normalizeBlank()
            ?.let { ALLOWED_INDUSTRY_PATTERN.findAll(it).map { match -> match.groupValues[1].toIndustryCandidate() }.toList() }
            .orEmpty()

    private fun String.toIndustryCandidate(): ParsedIndustryCandidate {
        val rawText = trim()
        val slashIndex = rawText.lastIndexOf('/')
        if (slashIndex > 0 && slashIndex < rawText.lastIndex) {
            val name = rawText.substring(0, slashIndex).normalizeBlank()
            val code = rawText.substring(slashIndex + 1).normalizeBlank()
            return ParsedIndustryCandidate(
                rawText = rawText,
                name = name,
                code = code,
            )
        }

        return ParsedIndustryCandidate(
            rawText = rawText,
            name = rawText.normalizeBlank(),
            code = null,
        )
    }

    private fun JsonNode.fieldText(fieldName: String): String? = path(fieldName).textOrNull()

    private fun JsonNode.textOrNull(): String? =
        when {
            isMissingNode || isNull -> null
            isString -> stringValue()
            isNumber -> numberValue().toString()
            else -> null
        }

    private fun String?.normalizeBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    private fun String?.toPositiveIntOrNull(): Int? =
        normalizeBlank()
            ?.toIntOrNull()
            ?.takeIf { it > 0 }

    private fun itemFailure(
        itemIndex: Int,
        sourceItemKey: String?,
        bidNtceNo: String?,
        bidNtceOrd: String?,
        errorCode: NaraBidNoticeLicenseLimitParseErrorCode,
        errorField: String?,
        errorMessage: String,
        rawItemJson: JsonNode,
    ): NaraBidNoticeLicenseLimitParseFailure =
        NaraBidNoticeLicenseLimitParseFailure(
            itemIndex = itemIndex,
            sourceItemKey = sourceItemKey,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            errorCode = errorCode,
            errorField = errorField,
            errorMessage = errorMessage,
            rawItemJson = rawItemJson,
        )

    private fun batchFailure(
        errorCode: NaraBidNoticeLicenseLimitParseErrorCode,
        errorField: String?,
        errorMessage: String,
    ): NaraBidNoticeLicenseLimitParseResult =
        NaraBidNoticeLicenseLimitParseResult.batchFailure(
            NaraBidNoticeLicenseLimitBatchFailure(
                errorCode = errorCode,
                errorField = errorField,
                errorMessage = errorMessage,
            ),
        )

    private fun sourceItemKey(
        bidNtceNo: String,
        bidNtceOrd: String,
        groupNo: String,
        sequenceNo: String,
    ): String = "$bidNtceNo:$bidNtceOrd:$groupNo:$sequenceNo"

    private fun sourceItemKeyOrNull(
        bidNtceNo: String?,
        bidNtceOrd: String?,
        groupNo: String?,
        sequenceNo: String?,
    ): String? =
        if (bidNtceNo.isNullOrBlank() || bidNtceOrd.isNullOrBlank() || groupNo.isNullOrBlank() || sequenceNo.isNullOrBlank()) {
            null
        } else {
            sourceItemKey(bidNtceNo, bidNtceOrd, groupNo, sequenceNo)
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
        private const val LIMIT_GROUP_NO = "lmtGrpNo"
        private const val LIMIT_SEQUENCE_NO = "lmtSno"
        private const val LICENSE_LIMIT_NAME = "lcnsLmtNm"
        private const val ALLOWED_INDUSTRY_LIST = "permsnIndstrytyList"
        private const val MAJOR_FIELD_LIST = "indstrytyMfrcFldList"

        private val SUCCESS_RESULT_CODES = setOf("00", "03")
        private val ALLOWED_INDUSTRY_PATTERN = Regex("""\[([^\[\]]+)]""")
    }
}
