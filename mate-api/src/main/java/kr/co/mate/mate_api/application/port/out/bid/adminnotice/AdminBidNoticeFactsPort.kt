package kr.co.mate.mate_api.application.port.out.bid.adminnotice

import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeFactsReadModel

/** 관리자 목록과 상세 품질 계산에 필요한 현재 공고 facts를 조회한다. */
interface AdminBidNoticeFactsPort {
    fun findByBidNoticeIds(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticeFactsReadModel>

    fun findByBidNoticeId(bidNoticeId: Long): AdminBidNoticeFactsReadModel?
}
