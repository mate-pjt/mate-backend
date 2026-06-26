package kr.co.mate.mate_api.application.port.input.bid.notice

import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult

/**
 * 사용자용 공고 조회 use case 계약이다.
 *
 * Web adapter는 이 port만 호출하고, persistence adapter나 jOOQ query shape는 알지 않는다.
 */
interface BidNoticeQueryUseCase {
    /**
     * 공고 목록 화면에 필요한 요약 데이터와 page metadata를 조회한다.
     */
    fun getBidNotices(query: BidNoticeListQuery): BidNoticeListResult

    /**
     * 내부 공고 id 기준으로 상세 화면 섹션 데이터를 조회한다.
     */
    fun getBidNotice(query: BidNoticeDetailQuery): BidNoticeDetailResult
}
