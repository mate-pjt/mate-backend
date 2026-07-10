package kr.co.mate.mate_api.application.port.input.bid.participationregion

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus

/**
 * 참가가능지역 원문 JSON 저장 접수 결과다.
 *
 * 정규화는 저장 transaction commit 이후 내부 이벤트로 비동기 처리된다.
 */
data class BidNoticeParticipationRegionSourcePayloadIngestResult(
    val sourcePayloadId: Long,
    val requestKey: String,
    val status: BidNoticeParticipationRegionSourcePayloadStatus,
    val receivedItemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val duplicate: Boolean,
)
