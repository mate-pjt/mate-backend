package kr.co.mate.mate_api.application.port.out.bid.notice

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDisplayFactsReadModel

/** 공개 상세과 관리자 목록이 공유하는 표시 상태 원천 facts 조회 포트다. */
interface BidNoticeDisplayFactsPort {
    fun findDisplayFactsByBidNoticeIds(bidNoticeIds: Set<Long>): Map<Long, BidNoticeDisplayFactsReadModel>

    fun findDisplayFactsByBidNoticeId(bidNoticeId: Long): BidNoticeDisplayFactsReadModel? =
        findDisplayFactsByBidNoticeIds(setOf(bidNoticeId))[bidNoticeId]
}
