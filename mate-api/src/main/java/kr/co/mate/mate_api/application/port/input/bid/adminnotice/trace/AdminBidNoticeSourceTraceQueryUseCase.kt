package kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace

/** 공고 처리 근거를 민감한 원문 없이 bounded page로 조회한다. */
fun interface AdminBidNoticeSourceTraceQueryUseCase {
    fun getSourceTraces(query: AdminBidNoticeSourceTraceQuery): AdminBidNoticeSourceTracePageResult
}
