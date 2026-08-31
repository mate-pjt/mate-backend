package kr.co.mate.mate_api.application.port.input.bid.relatednotice

import kr.co.mate.mate_api.global.exception.MateException

/** 과거 공고를 포함한 공개 공고 상세에서 현재 참여 가능한 같은 업종·품목 공고를 조회한다. */
fun interface RelatedBidNoticeQueryUseCase {
    /**
     * 저장된 기준 공고 또는 선택 분류의 업종·품목을 사용해 요청 시점에 진행 중인 관련 공고를 반환한다.
     * 기준 공고가 마감되거나 취소됐어도 조회하며, 삭제됐거나 일치 기준이 없으면 빈 목록을 반환한다.
     *
     * @param query 기준 공고, 선택 분류와 조회할 목록 범위
     * @return 현재 참여 가능한 관련 공고와 다음 목록 존재 여부
     * @throws MateException 기준 공고·선택 분류가 없거나 목록 범위가 올바르지 않은 경우
     */
    fun get(query: RelatedBidNoticeQuery): RelatedBidNoticeResult
}
