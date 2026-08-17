package kr.co.mate.mate_api.domain.bid.entity.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime

/** 공고 단위 기초금액 공개 여부와 확인·재확인·완전 snapshot 증거를 표현한다. */
data class BidNoticeBaseAmountCollectionState(
    val id: Long,
    val bidNoticeId: Long,
    val publicationStatus: BidNoticeBaseAmountPublicationStatus,
    val lastCheckedAt: OffsetDateTime?,
    val lastCompleteSnapshotAt: OffsetDateTime?,
    val lastCompleteSourcePayloadId: Long?,
    val nextCheckAt: OffsetDateTime?,
    val recheckEndedAt: OffsetDateTime?,
    val recheckEndReason: String?,
) {
    init {
        if ((lastCompleteSnapshotAt == null) != (lastCompleteSourcePayloadId == null)) {
            throw MateException(
                GlobalErrorCode.INTERNAL_SERVER_ERROR,
                "완전 단건 snapshot 시각과 payload ID는 함께 존재해야 합니다.",
            )
        }
    }
}
