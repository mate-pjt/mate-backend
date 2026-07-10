package kr.co.mate.mate_api.application.port.out.bid.participationregion.command

import java.time.OffsetDateTime

/**
 * 참가가능지역 원문 JSON 저장 데이터를 batch 실패 상태로 바꿀 때 사용하는 command다.
 */
data class BidNoticeParticipationRegionSourcePayloadMarkFailedCommand(
    val id: Long,
    val processedAt: OffsetDateTime,
    val itemCount: Int,
    val errorMessage: String,
)
