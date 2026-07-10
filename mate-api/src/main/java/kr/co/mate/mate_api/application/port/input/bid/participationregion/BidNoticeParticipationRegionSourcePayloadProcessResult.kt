package kr.co.mate.mate_api.application.port.input.bid.participationregion

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus

/**
 * 참가가능지역 원문 JSON 정규화 처리 결과다.
 */
data class BidNoticeParticipationRegionSourcePayloadProcessResult(
    val sourcePayloadId: Long,
    val processed: Boolean,
    val status: BidNoticeParticipationRegionSourcePayloadStatus?,
) {
    companion object {
        /**
         * 처리 대상이 없거나 이미 완료된 저장 데이터일 때 사용한다.
         */
        fun skipped(
            sourcePayloadId: Long,
            status: BidNoticeParticipationRegionSourcePayloadStatus? = null,
        ): BidNoticeParticipationRegionSourcePayloadProcessResult =
            BidNoticeParticipationRegionSourcePayloadProcessResult(
                sourcePayloadId = sourcePayloadId,
                processed = false,
                status = status,
            )
    }
}
