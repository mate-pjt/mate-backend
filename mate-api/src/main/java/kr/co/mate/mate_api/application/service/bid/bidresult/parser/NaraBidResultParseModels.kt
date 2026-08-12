package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import tools.jackson.databind.JsonNode

enum class NaraBidResultParseErrorCode {
    INVALID_ENVELOPE,
    NARA_RESULT_ERROR,
    ITEM_NOT_OBJECT,
    MISSING_FIELD,
    INVALID_FIELD_TYPE,
    INVALID_NUMBER,
    INVALID_DATE_TIME,
    INVALID_YN,
    INVALID_FIELD_PAIR,
    VALUE_TOO_LONG,
    UNEXPECTED_OPERATION_VALUE,
    UNEXPECTED_TARGET_KEY,
    INVALID_REBID_SEQUENCE,
}

data class NaraBidResultBatchFailure(
    val errorCode: NaraBidResultParseErrorCode,
    val errorField: String?,
    val errorMessage: String,
)

data class NaraBidResultItemFailure(
    val itemIndex: Int,
    val bidNoticeNo: String?,
    val bidNoticeOrder: String?,
    val sourceItemKey: String?,
    val errorCode: NaraBidResultParseErrorCode,
    val errorField: String?,
    val errorMessage: String,
    val rawItemJson: JsonNode,
)

data class NaraBidResultEnvelope(
    val status: NaraBidResultEnvelopeStatus,
    val pageNo: Int,
    val numOfRows: Int,
    val totalCount: Int,
    val items: List<JsonNode>,
)

enum class NaraBidResultEnvelopeStatus {
    HAS_ROWS,
    NO_ROWS,
}

sealed interface NaraBidResultEnvelopeParseResult {
    data class Success(
        val envelope: NaraBidResultEnvelope,
    ) : NaraBidResultEnvelopeParseResult

    data class Failure(
        val failure: NaraBidResultBatchFailure,
    ) : NaraBidResultEnvelopeParseResult
}

internal class NaraBidResultItemParseException(
    val errorCode: NaraBidResultParseErrorCode,
    val errorField: String?,
    message: String,
) : RuntimeException(message)
