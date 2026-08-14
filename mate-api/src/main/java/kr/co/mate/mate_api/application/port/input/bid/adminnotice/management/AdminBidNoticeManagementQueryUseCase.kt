package kr.co.mate.mate_api.application.port.input.bid.adminnotice.management

/** 공고 한 건의 현재 운영 요약을 조회한다. */
fun interface AdminBidNoticeManagementQueryUseCase {
    fun getManagementSummary(query: AdminBidNoticeManagementQuery): AdminBidNoticeManagementResult
}
