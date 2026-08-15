package kr.co.mate.mate_api.application.port.out.bid.adminnotice.query

data class AdminBidNoticeSourceTracePageQuery(
    val bidNoticeId: Long,
    val page: Int,
    val size: Int,
) {
    val offset: Int
        get() = page * size
}
