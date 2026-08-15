package kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit

fun interface AdminBidNoticeAuditEventQueryUseCase {
    fun getAuditEvents(query: AdminBidNoticeAuditEventQuery): AdminBidNoticeAuditEventPageResult
}
