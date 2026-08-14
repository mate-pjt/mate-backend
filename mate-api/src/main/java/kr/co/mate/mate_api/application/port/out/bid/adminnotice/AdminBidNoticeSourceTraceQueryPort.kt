package kr.co.mate.mate_api.application.port.out.bid.adminnotice

import kr.co.mate.mate_api.application.port.out.bid.adminnotice.query.AdminBidNoticeSourceTracePageQuery
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeSourceTracePageReadModel

/** 공고가 포함된 수집 처리 근거를 원문 본문 없이 조회한다. */
interface AdminBidNoticeSourceTraceQueryPort {
    fun findPage(query: AdminBidNoticeSourceTracePageQuery): AdminBidNoticeSourceTracePageReadModel
}
