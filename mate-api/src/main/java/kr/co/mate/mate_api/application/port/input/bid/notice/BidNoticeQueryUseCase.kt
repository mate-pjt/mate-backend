package kr.co.mate.mate_api.application.port.input.bid.notice

import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.global.exception.MateException

/**
 * 사용자용 공고 조회 use case 계약이다.
 *
 * Web adapter는 이 port만 호출하고, persistence adapter나 jOOQ query shape는 알지 않는다.
 */
interface BidNoticeQueryUseCase {
    /**
     * 사용자에게 공개된 공고만 목록 화면의 요약 정보와 페이지 정보를 함께 조회한다.
     *
     * @param query 사용자 목록의 검색·필터·정렬과 0부터 시작하는 페이지 조건
     * @return 같은 공개 조건으로 계산한 전체 수와 현재 페이지 공고
     */
    fun getBidNotices(query: BidNoticeListQuery): BidNoticeListResult

    /**
     * 내부 공고 ID 기준으로 사용자 공개가 확정된 상세 화면 섹션을 조회한다.
     *
     * @param query 조회할 공고 ID와, 물품·용역 공고에서 선택한 분류번호가 있다면 그 값
     * @return 공개 공고의 상세 데이터와 검증된 분류 선택
     * @throws MateException 공고가 없거나 삭제·미공개 상태이거나 선택 분류가 없는 경우
     */
    fun getBidNotice(query: BidNoticeDetailQuery): BidNoticeDetailResult
}
