package kr.co.mate.mate_api.application.service.bid.participationregion.parser

import tools.jackson.databind.JsonNode

/**
 * 나라장터 참가가능지역 item 한 건을 파싱하지 못한 실패다.
 */
data class NaraBidNoticeParticipationRegionParseFailure(
    val itemIndex: Int,
    val sourceItemKey: String?,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val rawRegionName: String?,
    val errorCode: NaraBidNoticeParticipationRegionParseErrorCode,
    val errorField: String?,
    val errorMessage: String,
    val rawItemJson: JsonNode,
)
