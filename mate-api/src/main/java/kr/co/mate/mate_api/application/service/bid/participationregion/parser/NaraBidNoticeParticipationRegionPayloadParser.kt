package kr.co.mate.mate_api.application.service.bid.participationregion.parser

import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseErrorCode.INVALID_ENVELOPE
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseErrorCode.INVALID_LIMIT_SEQUENCE_NO
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseErrorCode.INVALID_REGISTRATION_DATE
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseErrorCode.ITEM_NOT_OBJECT
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseErrorCode.MISSING_BID_NOTICE_NO
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseErrorCode.MISSING_BID_NOTICE_ORDER
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseErrorCode.MISSING_REGION_NAME
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseErrorCode.NARA_RESULT_ERROR
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/**
 * 나라장터 참가가능지역 원문 JSON을 정규화 전 중간 모델로 파싱한다.
 *
 * 이 parser는 DB 저장이나 지역 마스터 매칭을 하지 않는다.
 * 응답 envelope 확인과 공고번호/차수/제한순번/참가가능지역명, 지역 유효기간 판단용 등록일 추출만 담당한다.
 */
@Component
class NaraBidNoticeParticipationRegionPayloadParser {
    /**
     * 나라장터 응답 envelope를 확인하고 참가가능지역 item 목록을 파싱한다.
     */
    fun parse(payloadJson: JsonNode): NaraBidNoticeParticipationRegionParseResult {
        val response = payloadJson.path(RESPONSE)
        if (!response.isObject) {
            return batchFailure(INVALID_ENVELOPE, RESPONSE, "나라장터 참가가능지역 응답 envelope.response가 없습니다.")
        }

        val header = response.path(HEADER)
        if (!header.isObject) {
            return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$HEADER", "나라장터 참가가능지역 응답 header가 없습니다.")
        }

        val resultCode = header.path(RESULT_CODE).textOrNull()
        val resultMsg = header.path(RESULT_MSG).textOrNull()
        if (resultCode !in SUCCESS_RESULT_CODES) {
            return batchFailure(
                NARA_RESULT_ERROR,
                "$RESPONSE.$HEADER.$RESULT_CODE",
                "나라장터 참가가능지역 응답 resultCode가 정상 코드가 아닙니다. resultCode=${resultCode ?: "null"}, resultMsg=${resultMsg ?: ""}",
            )
        }

        val body = response.path(BODY)
        if (!body.isObject) {
            return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$BODY", "나라장터 참가가능지역 응답 body가 없습니다.")
        }

        val items =
            extractItems(body)
                ?: return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$BODY.$ITEMS", "나라장터 참가가능지역 응답 items 구조가 올바르지 않습니다.")

        return parseItems(items)
    }

    private fun parseItems(items: List<JsonNode>): NaraBidNoticeParticipationRegionParseResult {
        val parsedItems = mutableListOf<NaraBidNoticeParticipationRegionParsedItem>()
        val itemFailures = mutableListOf<NaraBidNoticeParticipationRegionParseFailure>()

        items.forEachIndexed { index, item ->
            val itemFailure = validateItem(index, item)
            if (itemFailure != null) {
                itemFailures += itemFailure
            } else {
                parsedItems += item.toParsedItem(index)
            }
        }

        return NaraBidNoticeParticipationRegionParseResult(
            parsedItems = parsedItems,
            itemFailures = itemFailures,
            batchFailure = null,
        )
    }

    private fun validateItem(
        index: Int,
        item: JsonNode,
    ): NaraBidNoticeParticipationRegionParseFailure? {
        if (!item.isObject) {
            return itemFailure(index, null, null, null, null, ITEM_NOT_OBJECT, null, "나라장터 참가가능지역 item이 JSON 객체가 아닙니다.", item)
        }

        val bidNtceNo = item.fieldText(BID_NTCE_NO)
        val bidNtceOrd = item.fieldText(BID_NTCE_ORD)
        val limitSequenceNoText = item.fieldText(LIMIT_SEQUENCE_NO)
        val rawRegionName = item.fieldText(PARTICIPATION_REGION_NAME).normalizeBlank()
        val sourceItemKey = sourceItemKeyOrNull(bidNtceNo, bidNtceOrd, limitSequenceNoText, rawRegionName)

        if (bidNtceNo.isNullOrBlank()) {
            return itemFailure(
                index,
                sourceItemKey,
                bidNtceNo,
                bidNtceOrd,
                rawRegionName,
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
                rawRegionName,
                MISSING_BID_NOTICE_ORDER,
                BID_NTCE_ORD,
                "공고차수 bidNtceOrd가 없습니다.",
                item,
            )
        }

        if (rawRegionName.isNullOrBlank()) {
            return itemFailure(
                index,
                sourceItemKey,
                bidNtceNo,
                bidNtceOrd,
                rawRegionName,
                MISSING_REGION_NAME,
                PARTICIPATION_REGION_NAME,
                "참가가능지역명 prtcptPsblRgnNm이 없습니다.",
                item,
            )
        }

        if (limitSequenceNoText.normalizeBlank() != null && limitSequenceNoText.toPositiveIntOrNull() == null) {
            return itemFailure(
                index,
                sourceItemKey,
                bidNtceNo,
                bidNtceOrd,
                rawRegionName,
                INVALID_LIMIT_SEQUENCE_NO,
                LIMIT_SEQUENCE_NO,
                "제한순번 lmtSno가 올바르지 않습니다.",
                item,
            )
        }

        val registrationDateText = item.fieldText(REGISTRATION_DATE).normalizeBlank()
        if (registrationDateText != null && registrationDateText.toRegionReferenceDateOrNull() == null) {
            return itemFailure(
                index,
                sourceItemKey,
                bidNtceNo,
                bidNtceOrd,
                rawRegionName,
                INVALID_REGISTRATION_DATE,
                REGISTRATION_DATE,
                "등록일시 rgstDt를 yyyy-MM-dd HH:mm:ss 시각으로 해석할 수 없습니다.",
                item,
            )
        }

        return null
    }

    private fun JsonNode.toParsedItem(index: Int): NaraBidNoticeParticipationRegionParsedItem {
        val bidNtceNo = fieldText(BID_NTCE_NO) ?: ""
        val bidNtceOrd = fieldText(BID_NTCE_ORD) ?: ""
        val rawRegionName = fieldText(PARTICIPATION_REGION_NAME).normalizeBlank() ?: ""
        val limitSequenceNo = fieldText(LIMIT_SEQUENCE_NO).toPositiveIntOrNull()

        return NaraBidNoticeParticipationRegionParsedItem(
            itemIndex = index,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            sourceItemKey = sourceItemKey(bidNtceNo, bidNtceOrd, limitSequenceNo, rawRegionName),
            limitSequenceNo = limitSequenceNo,
            rawRegionName = rawRegionName,
            regionReferenceDate = fieldText(REGISTRATION_DATE).toRegionReferenceDateOrNull(),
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

    private fun String?.toRegionReferenceDateOrNull(): LocalDate? {
        val text = normalizeBlank() ?: return null
        return try {
            LocalDateTime.parse(text, NARA_DATE_TIME_FORMATTER).toLocalDate()
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private fun itemFailure(
        itemIndex: Int,
        sourceItemKey: String?,
        bidNtceNo: String?,
        bidNtceOrd: String?,
        rawRegionName: String?,
        errorCode: NaraBidNoticeParticipationRegionParseErrorCode,
        errorField: String?,
        errorMessage: String,
        rawItemJson: JsonNode,
    ): NaraBidNoticeParticipationRegionParseFailure =
        NaraBidNoticeParticipationRegionParseFailure(
            itemIndex = itemIndex,
            sourceItemKey = sourceItemKey,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            rawRegionName = rawRegionName,
            errorCode = errorCode,
            errorField = errorField,
            errorMessage = errorMessage,
            rawItemJson = rawItemJson,
        )

    private fun batchFailure(
        errorCode: NaraBidNoticeParticipationRegionParseErrorCode,
        errorField: String?,
        errorMessage: String,
    ): NaraBidNoticeParticipationRegionParseResult =
        NaraBidNoticeParticipationRegionParseResult.batchFailure(
            NaraBidNoticeParticipationRegionBatchFailure(
                errorCode = errorCode,
                errorField = errorField,
                errorMessage = errorMessage,
            ),
        )

    private fun sourceItemKeyOrNull(
        bidNtceNo: String?,
        bidNtceOrd: String?,
        limitSequenceNo: String?,
        rawRegionName: String?,
    ): String? =
        if (bidNtceNo.isNullOrBlank() || bidNtceOrd.isNullOrBlank() || rawRegionName.isNullOrBlank()) {
            null
        } else {
            sourceItemKey(bidNtceNo, bidNtceOrd, limitSequenceNo.toPositiveIntOrNull(), rawRegionName)
        }

    private fun sourceItemKey(
        bidNtceNo: String,
        bidNtceOrd: String,
        limitSequenceNo: Int?,
        rawRegionName: String,
    ): String = "$bidNtceNo:$bidNtceOrd:${limitSequenceNo ?: "NO_SEQUENCE"}:$rawRegionName"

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
        private const val LIMIT_SEQUENCE_NO = "lmtSno"
        private const val PARTICIPATION_REGION_NAME = "prtcptPsblRgnNm"
        private const val REGISTRATION_DATE = "rgstDt"
        private val SUCCESS_RESULT_CODES = setOf("00", "0", "NORMAL_SERVICE")
        private val NARA_DATE_TIME_FORMATTER =
            DateTimeFormatter
                .ofPattern("uuuu-MM-dd HH:mm:ss")
                .withResolverStyle(ResolverStyle.STRICT)
    }
}
