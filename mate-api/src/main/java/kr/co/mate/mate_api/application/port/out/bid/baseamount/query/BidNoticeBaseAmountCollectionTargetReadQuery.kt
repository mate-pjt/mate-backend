package kr.co.mate.mate_api.application.port.out.bid.baseamount.query

import java.time.OffsetDateTime

/** 만료 상태를 정리하고 현재 재확인 대상을 조회할 persistence 조건이다. */
data class BidNoticeBaseAmountCollectionTargetReadQuery(
    val currentAt: OffsetDateTime,
    val limit: Int,
)
