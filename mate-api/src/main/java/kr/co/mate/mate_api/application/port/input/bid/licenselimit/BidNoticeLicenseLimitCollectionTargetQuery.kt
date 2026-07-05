package kr.co.mate.mate_api.application.port.input.bid.licenselimit

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.LocalDate

/**
 * 면허제한 수집 대상 공고를 조회할 때 application service가 사용하는 조건이다.
 */
data class BidNoticeLicenseLimitCollectionTargetQuery(
    val mode: CollectionTargetMode,
    val bidType: BidType?,
    val fromBidNoticeDate: LocalDate?,
    val toBidNoticeDate: LocalDate?,
    val onlyOpen: Boolean,
    val includeFailed: Boolean,
    val limit: Int,
) {
    companion object {
        const val DEFAULT_LIMIT = 100
        const val MAX_LIMIT = 1000
    }
}
