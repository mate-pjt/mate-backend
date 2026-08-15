package kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit

data class AdminBidNoticeAuditEventQuery(
    val bidNoticeId: Long,
    val page: Int = DEFAULT_PAGE,
    val size: Int = DEFAULT_SIZE,
) {
    companion object {
        const val DEFAULT_PAGE = 0
        const val DEFAULT_SIZE = 20
        const val MAX_SIZE = 100
    }
}
