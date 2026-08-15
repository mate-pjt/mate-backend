package kr.co.mate.mate_api.application.service.bid.participationregion.parser

import tools.jackson.databind.JsonNode
import java.time.LocalDate

/**
 * 나라장터 참가가능지역 item을 정규화 저장 전 중간 값으로 파싱한 결과다.
 */
data class NaraBidNoticeParticipationRegionParsedItem(
    val itemIndex: Int,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val sourceItemKey: String,
    val limitSequenceNo: Int?,
    val rawRegionName: String,
    val regionReferenceDate: LocalDate?,
    val rawItemJson: JsonNode,
)
