package kr.co.mate.mate_api.application.port.out.bid.notice

import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticePageResult

/**
 * 공고 조회 전용 persistence port다.
 *
 * Application service는 이 port를 통해 목록 page와 상세 read model만 얻고, jOOQ record는 직접 다루지 않는다.
 */
interface BidNoticeQueryPort {
    /**
     * 조건에 맞는 active 공고 page와 total count를 함께 조회한다.
     */
    fun findPage(query: BidNoticePageQuery): BidNoticePageResult

    /**
     * 내부 id 기준 상세 read model을 조회한다.
     */
    fun findDetail(query: BidNoticeDetailQuery): BidNoticeDetailReadModel?
}
