package kr.co.mate.mate_api.application.port.out.bid.adminnotice.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 관리자 공고 목록의 기초금액·분류 catalog 요약 facts를 page 단위로 조회한다. */
fun interface AdminBidNoticeBaseAmountSummaryPort {
    /** 빈 입력은 빈 map으로, 그 외에는 요청한 active 공고 전체의 summary를 반환한다. */
    fun findByBidNoticeIds(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticeBaseAmountSummaryFacts>
}

/** web에 노출하지 않는 snapshot payload pair를 포함한 내부 summary facts다. */
data class AdminBidNoticeBaseAmountSummaryFacts(
    val bidNoticeId: Long,
    val bidType: BidType,
    val knownClassificationCount: Int,
    val providedValueCount: Int,
    val minBaseAmount: BigDecimal?,
    val maxBaseAmount: BigDecimal?,
    val lastCompleteSnapshotAt: OffsetDateTime?,
    val lastCompleteSourcePayloadId: Long?,
)
