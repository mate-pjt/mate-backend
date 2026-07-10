package kr.co.mate.mate_api.application.port.out.bid.participationregion.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus

/**
 * 참가가능지역 정규화 DB 쓰기 결과다.
 */
data class BidNoticeParticipationRegionNormalizeResult(
    val sourcePayloadId: Long,
    val requestKey: String,
    val status: BidNoticeParticipationRegionSourcePayloadStatus,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val normalizedRegionCount: Int,
)
