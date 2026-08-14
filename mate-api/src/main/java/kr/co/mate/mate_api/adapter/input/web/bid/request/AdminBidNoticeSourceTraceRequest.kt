package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceQuery

data class AdminBidNoticeSourceTraceRequest(
    @field:Min(0)
    val page: Int = AdminBidNoticeSourceTraceQuery.DEFAULT_PAGE,
    @field:Min(1)
    @field:Max(AdminBidNoticeSourceTraceQuery.MAX_SIZE.toLong())
    val size: Int = AdminBidNoticeSourceTraceQuery.DEFAULT_SIZE,
)

fun AdminBidNoticeSourceTraceRequest.toQuery(bidNoticeId: Long) =
    AdminBidNoticeSourceTraceQuery(bidNoticeId = bidNoticeId, page = page, size = size)
