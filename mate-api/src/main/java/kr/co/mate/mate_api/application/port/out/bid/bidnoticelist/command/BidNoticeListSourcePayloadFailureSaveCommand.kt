package kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command

import tools.jackson.databind.JsonNode

/**
 * 공고 목록 원문 안의 개별 항목 정규화 실패를 저장하기 위한 command다.
 *
 * sourceItemKey는 가능하면 공고번호+차수처럼 사람이 원인을 추적할 수 있는 값으로 채운다.
 */
data class BidNoticeListSourcePayloadFailureSaveCommand(
    val sourcePayloadId: Long,
    val itemIndex: Int,
    val sourceItemKey: String?,
    val errorCode: String,
    val errorField: String?,
    val errorMessage: String,
    val rawItemJson: JsonNode,
)
