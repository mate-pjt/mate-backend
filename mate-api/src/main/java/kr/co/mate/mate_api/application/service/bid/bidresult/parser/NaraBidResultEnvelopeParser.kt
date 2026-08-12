package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** 나라장터 공통 envelope과 pagination만 해석한다. */
@Component
class NaraBidResultEnvelopeParser {
    fun parse(
        payloadJson: JsonNode,
        requestedPageNo: Int,
        requestedNumOfRows: Int,
    ): NaraBidResultEnvelopeParseResult {
        if (requestedPageNo <= 0 || requestedNumOfRows <= 0) {
            return failure(INVALID_ENVELOPE, null, "요청 pageNo와 numOfRows는 양수여야 합니다.")
        }

        val response = payloadJson.path(RESPONSE)
        val header = response.path(HEADER)
        if (!response.isObject || !header.isObject) {
            return failure(INVALID_ENVELOPE, RESPONSE, "나라장터 응답 envelope이 올바르지 않습니다.")
        }

        val resultCode = header.path(RESULT_CODE).scalarText()
        val resultMessage = header.path(RESULT_MESSAGE).scalarText().orEmpty()
        if (resultCode == NO_DATA_RESULT_CODE) {
            return noRows(response.path(BODY), requestedPageNo, requestedNumOfRows)
        }
        if (resultCode != SUCCESS_RESULT_CODE) {
            return failure(
                NARA_RESULT_ERROR,
                "$RESPONSE.$HEADER.$RESULT_CODE",
                "나라장터 응답 resultCode가 정상이 아닙니다. resultCode=${resultCode ?: "null"}, resultMsg=$resultMessage",
            )
        }

        val body = response.path(BODY)
        if (!body.isObject) {
            return failure(INVALID_ENVELOPE, "$RESPONSE.$BODY", "나라장터 응답 body가 없습니다.")
        }
        val pageNo = body.positiveInt(PAGE_NO) ?: return invalidPositiveInt(PAGE_NO)
        val numOfRows = body.positiveInt(NUM_OF_ROWS) ?: return invalidPositiveInt(NUM_OF_ROWS)
        val totalCount = body.nonNegativeInt(TOTAL_COUNT) ?: return invalidNonNegativeInt(TOTAL_COUNT)
        if (pageNo != requestedPageNo || numOfRows != requestedNumOfRows) {
            return failure(
                INVALID_ENVELOPE,
                "$RESPONSE.$BODY",
                "나라장터 응답 pagination이 요청과 다릅니다. pageNo=$pageNo, numOfRows=$numOfRows",
            )
        }

        val items = extractItems(body, totalCount) ?: return invalidItems()
        if (totalCount == 0 && items.isNotEmpty()) return invalidItems()
        if (totalCount > 0 && items.isEmpty()) return invalidItems()
        if (items.size > numOfRows || items.size > totalCount) return invalidItems()

        return NaraBidResultEnvelopeParseResult.Success(
            NaraBidResultEnvelope(
                status = if (totalCount == 0) NaraBidResultEnvelopeStatus.NO_ROWS else NaraBidResultEnvelopeStatus.HAS_ROWS,
                pageNo = pageNo,
                numOfRows = numOfRows,
                totalCount = totalCount,
                items = items,
            ),
        )
    }

    private fun noRows(
        body: JsonNode,
        requestedPageNo: Int,
        requestedNumOfRows: Int,
    ): NaraBidResultEnvelopeParseResult {
        if (!body.isMissingNode && !body.isNull && !body.isObject) {
            return failure(INVALID_ENVELOPE, "$RESPONSE.$BODY", "resultCode=03 응답 body 구조가 올바르지 않습니다.")
        }
        if (body.isObject) {
            val pageNoNode = body.path(PAGE_NO)
            if (!pageNoNode.isMissingNode && !pageNoNode.isNull) {
                val pageNo = body.optionalInt(PAGE_NO) ?: return invalidPositiveInt(PAGE_NO)
                if (pageNo != requestedPageNo) return invalidPositiveInt(PAGE_NO)
            }
            val numOfRowsNode = body.path(NUM_OF_ROWS)
            if (!numOfRowsNode.isMissingNode && !numOfRowsNode.isNull) {
                val numOfRows = body.optionalInt(NUM_OF_ROWS) ?: return invalidPositiveInt(NUM_OF_ROWS)
                if (numOfRows != requestedNumOfRows) return invalidPositiveInt(NUM_OF_ROWS)
            }
            val totalCountNode = body.path(TOTAL_COUNT)
            if (!totalCountNode.isMissingNode && !totalCountNode.isNull) {
                val totalCount = body.optionalInt(TOTAL_COUNT) ?: return invalidNonNegativeInt(TOTAL_COUNT)
                if (totalCount != 0) return invalidNonNegativeInt(TOTAL_COUNT)
            }
            val items = body.path(ITEMS)
            if (!items.isMissingNode && !items.isNull && !items.isEmptyString()) {
                val parsedItems = extractItems(body, 0) ?: return invalidItems()
                if (parsedItems.isNotEmpty()) return invalidItems()
            }
        }
        return NaraBidResultEnvelopeParseResult.Success(
            NaraBidResultEnvelope(
                status = NaraBidResultEnvelopeStatus.NO_ROWS,
                pageNo = requestedPageNo,
                numOfRows = requestedNumOfRows,
                totalCount = 0,
                items = emptyList(),
            ),
        )
    }

    private fun extractItems(
        body: JsonNode,
        totalCount: Int,
    ): List<JsonNode>? {
        val items = body.path(ITEMS)
        if (items.isMissingNode || items.isNull || items.isEmptyString()) return if (totalCount == 0) emptyList() else null
        if (!items.isObject) return null

        val item = items.path(ITEM)
        return when {
            item.isArray -> item.toList()
            item.isObject -> listOf(item)
            item.isMissingNode || item.isNull || item.isEmptyString() -> if (totalCount == 0) emptyList() else null
            else -> null
        }
    }

    private fun JsonNode.positiveInt(field: String): Int? = optionalInt(field)?.takeIf { it > 0 }

    private fun JsonNode.nonNegativeInt(field: String): Int? = optionalInt(field)?.takeIf { it >= 0 }

    private fun JsonNode.optionalInt(field: String): Int? {
        val node = path(field)
        if (node.isMissingNode || node.isNull) return null
        if (node.isIntegralNumber) return node.intValue()
        if (node.isString) return node.stringValue().trim().toIntOrNull()
        return null
    }

    private fun JsonNode.scalarText(): String? =
        when {
            isString -> stringValue().trim()
            isNumber -> numberValue().toString()
            else -> null
        }

    private fun JsonNode.isEmptyString(): Boolean = isString && stringValue().isBlank()

    private fun invalidPositiveInt(field: String) = failure(INVALID_ENVELOPE, "$RESPONSE.$BODY.$field", "$field 값은 요청과 일치하는 양의 정수여야 합니다.")

    private fun invalidNonNegativeInt(field: String) = failure(INVALID_ENVELOPE, "$RESPONSE.$BODY.$field", "$field 값은 0 이상의 정수여야 합니다.")

    private fun invalidItems() = failure(INVALID_ENVELOPE, "$RESPONSE.$BODY.$ITEMS", "나라장터 응답 items와 pagination이 일치하지 않습니다.")

    private fun failure(
        errorCode: NaraBidResultParseErrorCode,
        errorField: String?,
        errorMessage: String,
    ) = NaraBidResultEnvelopeParseResult.Failure(NaraBidResultBatchFailure(errorCode, errorField, errorMessage))

    private companion object {
        const val RESPONSE = "response"
        const val HEADER = "header"
        const val BODY = "body"
        const val ITEMS = "items"
        const val ITEM = "item"
        const val RESULT_CODE = "resultCode"
        const val RESULT_MESSAGE = "resultMsg"
        const val PAGE_NO = "pageNo"
        const val NUM_OF_ROWS = "numOfRows"
        const val TOTAL_COUNT = "totalCount"
        const val SUCCESS_RESULT_CODE = "00"
        const val NO_DATA_RESULT_CODE = "03"
    }
}

private val INVALID_ENVELOPE = NaraBidResultParseErrorCode.INVALID_ENVELOPE
private val NARA_RESULT_ERROR = NaraBidResultParseErrorCode.NARA_RESULT_ERROR
