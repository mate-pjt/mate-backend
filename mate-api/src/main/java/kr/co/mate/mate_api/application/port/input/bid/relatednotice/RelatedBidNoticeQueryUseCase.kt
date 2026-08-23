package kr.co.mate.mate_api.application.port.input.bid.relatednotice

/** 공개 공고 상세에서 같은 업종·품목 최근공고 Slice를 조회한다. */
fun interface RelatedBidNoticeQueryUseCase {
    /** 현재 공고 또는 선택 분류를 기준으로 관련 활성 공고를 반환한다. */
    fun get(query: RelatedBidNoticeQuery): RelatedBidNoticeResult
}
