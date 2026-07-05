package kr.co.mate.mate_api.application.service.bid.licenselimit.parser

import tools.jackson.databind.JsonNode

/**
 * 나라장터 면허제한 item 하나를 파싱하지 못했을 때 남기는 실패 정보다.
 *
 * 같은 payload 안의 다른 item은 계속 처리할 수 있으므로 batch 실패와 분리한다.
 */
data class NaraBidNoticeLicenseLimitParseFailure(
    val itemIndex: Int,
    val sourceItemKey: String?,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val errorCode: NaraBidNoticeLicenseLimitParseErrorCode,
    val errorField: String?,
    val errorMessage: String,
    val rawItemJson: JsonNode,
)
