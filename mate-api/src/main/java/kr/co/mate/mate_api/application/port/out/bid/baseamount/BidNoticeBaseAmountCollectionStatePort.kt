package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionLifecycleSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCompleteSnapshotSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import java.time.OffsetDateTime

/** 공고 단위 기초금액 공개·재확인·완전 snapshot state를 저장하는 output port다. */
interface BidNoticeBaseAmountCollectionStatePort {
    /** 공고별 collection state를 잠금 없이 조회한다. */
    fun findAll(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeBaseAmountCollectionState>

    /** 공고 ID 순서로 collection state를 잠그고 모든 대상 상태를 반환한다. */
    fun lockAll(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeBaseAmountCollectionState>

    /** 공식 값이 존재하는 공고 state를 PUBLISHED로 전환한다. */
    fun markPublished(
        stateId: Long,
        updatedAt: OffsetDateTime,
    )

    /** application이 결정한 확인·재확인 lifecycle을 한 행에 저장한다. */
    fun saveLifecycle(command: BidNoticeBaseAmountCollectionLifecycleSaveCommand)

    /** 기존보다 최신인 완전 단건 payload일 때만 snapshot 시각과 payload ID pair를 저장한다. */
    fun saveCompleteSnapshot(command: BidNoticeBaseAmountCompleteSnapshotSaveCommand): Boolean
}
