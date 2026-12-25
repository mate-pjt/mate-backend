package kr.co.mate.mate_api.application.port.input.bid.analysis

/** 개찰에 참여한 업체를 찾는다. */
fun interface BidderSearchUseCase {
    /**
     * 상호의 일부나 사업자번호로 업체를 찾는다.
     *
     * @param keyword 상호의 일부(두 글자 이상) 또는 사업자번호 열 자리. 사업자번호의 하이픈은 있어도 된다.
     * @return 상호가 검색어와 같거나 검색어로 시작하는 업체부터 최대 10곳. 없으면 빈 목록
     * @throws kr.co.mate.mate_api.global.exception.MateException 검색어가 너무 짧거나 긴 경우
     */
    fun search(keyword: String): List<BidderSearchResult>
}

data class BidderSearchResult(
    val bidderId: Int,
    val companyName: String,
    val mainRegion: String?,
    /** 최근 12개월 동안 참여한 개찰 수 */
    val bidCount: Int,
)
