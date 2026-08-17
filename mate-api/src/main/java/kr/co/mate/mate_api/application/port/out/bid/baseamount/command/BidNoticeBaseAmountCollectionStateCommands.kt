package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import java.time.OffsetDateTime

/** application이 결정한 공고 단위 기초금액 재확인 lifecycle 저장 명령이다. */
data class BidNoticeBaseAmountCollectionLifecycleSaveCommand(
    val stateId: Long,
    val publicationStatus: BidNoticeBaseAmountPublicationStatus,
    val lastCheckedAt: OffsetDateTime?,
    val nextCheckAt: OffsetDateTime?,
    val recheckEndedAt: OffsetDateTime?,
    val recheckEndReason: String?,
    val updatedAt: OffsetDateTime,
)

/** 완전성이 검증된 단건 payload의 시각과 ID를 원자적으로 저장하는 명령이다. */
data class BidNoticeBaseAmountCompleteSnapshotSaveCommand(
    val stateId: Long,
    val sourcePayloadId: Long,
    val sourcePayloadFetchedAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)
