package kr.co.mate.mate_api.application.port.out.bid.licenselimit.query

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.CollectionTargetMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.LocalDate

/**
 * 면허제한 수집 대상 공고를 DB에서 조회할 때 persistence adapter가 사용하는 조건이다.
 */
data class BidNoticeLicenseLimitCollectionTargetReadQuery(
    val mode: CollectionTargetMode,
    val bidType: BidType?,
    val fromBidNoticeDate: LocalDate?,
    val toBidNoticeDate: LocalDate?,
    val onlyOpen: Boolean,
    val includeFailed: Boolean,
    val limit: Int,
)
