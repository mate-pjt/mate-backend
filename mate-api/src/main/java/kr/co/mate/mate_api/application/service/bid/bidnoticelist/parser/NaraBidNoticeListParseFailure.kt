package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import tools.jackson.databind.JsonNode

/**
 * 하나의 나라장터 item에서 발생한 데이터 품질 오류다.
 *
 * rawItemJson을 그대로 보존해서 운영자가 원본 값을 보고 보정하거나 재처리할 수 있게 한다.
 */
data class NaraBidNoticeListParseFailure(
    val itemIndex: Int,
    val sourceItemKey: String?,
    val errorCode: NaraBidNoticeListParseErrorCode,
    val errorField: String?,
    val errorMessage: String,
    val rawItemJson: JsonNode,
)
