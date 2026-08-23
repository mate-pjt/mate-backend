package kr.co.mate.mate_api.application.port.input.bid.relatednotice

/** 같은 업종·품목 최근공고 Slice를 조회할 때 application service에 전달하는 값이다. */
data class RelatedBidNoticeQuery(
    val bidNoticeId: Long,
    val bidClsfcNo: String? = null,
    val page: Int = DEFAULT_PAGE,
    val size: Int = DEFAULT_SIZE,
) {
    companion object {
        const val DEFAULT_PAGE = 0
        const val DEFAULT_SIZE = 20
        const val MAX_SIZE = 100
    }
}
