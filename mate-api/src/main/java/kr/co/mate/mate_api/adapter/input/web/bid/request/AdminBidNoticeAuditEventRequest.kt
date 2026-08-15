package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventQuery

data class AdminBidNoticeAuditEventRequest(
    @field:Min(0)
    val page: Int = AdminBidNoticeAuditEventQuery.DEFAULT_PAGE,
    @field:Min(1)
    @field:Max(AdminBidNoticeAuditEventQuery.MAX_SIZE.toLong())
    val size: Int = AdminBidNoticeAuditEventQuery.DEFAULT_SIZE,
)

fun AdminBidNoticeAuditEventRequest.toQuery(bidNoticeId: Long) =
    AdminBidNoticeAuditEventQuery(bidNoticeId = bidNoticeId, page = page, size = size)
