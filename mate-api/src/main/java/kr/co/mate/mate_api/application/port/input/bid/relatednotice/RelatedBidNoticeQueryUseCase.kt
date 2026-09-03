package kr.co.mate.mate_api.application.port.input.bid.relatednotice

import kr.co.mate.mate_api.global.exception.MateException

/** 공개 공고 상세에서 기준 공고와 업종·품목이 같고 현재 참여 가능한 공고를 조회한다. */
fun interface RelatedBidNoticeQueryUseCase {
    /**
     * 기준 공고는 추천 대상이 아니라 업종·품목을 비교하는 기준이므로 마감되거나 취소됐어도 사용할 수 있다.
     * 반면 추천 결과는 지금 참여할 공고를 안내하므로 요청 시점에 진행 중인 공고만 포함한다.
     * 삭제·미공개 기준 공고는 존재하지 않는 공고와 같은 오류이며, 공개 공고에 비교할 업종·품목이 없을 때만 빈 목록을 반환한다.
     *
     * @param query 비교 기준 공고 ID, 선택한 물품 분류와 0부터 시작하는 페이지·1~100개의 목록 크기
     * @return 현재 참여 가능한 관련공고와 다음 페이지 존재 여부. 비교 기준이 없으면 빈 목록
     * @throws MateException 기준 공고가 삭제·미공개 상태이거나 없고, 선택 분류가 없거나 공고 ID·페이지 범위가 올바르지 않은 경우
     */
    fun get(query: RelatedBidNoticeQuery): RelatedBidNoticeResult
}
