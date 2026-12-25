package kr.co.mate.mate_api.adapter.input.web.bid.analysis.request

/** 업체 검색 요청이다. */
data class BidderSearchRequest(
    /** 상호의 일부 또는 사업자번호 */
    val keyword: String,
)
