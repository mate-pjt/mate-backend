package kr.co.mate.mate_api.domain.bid.repository

import kr.co.mate.mate_api.domain.bid.entity.BidNotice
import org.springframework.data.jpa.repository.JpaRepository

interface BidNoticeRepository : JpaRepository<BidNotice, Long> {
    fun findByBidNtceNo(bidNtceNo: String): BidNotice?

    fun findByBidNtceNoIn(bidNtceNos: List<String>): List<BidNotice>

    fun findByBidNtceNoInAndBidNtceOrdIn(
        bidNtceNos: List<String>,
        bidNtceOrds: List<String>,
    ): List<BidNotice>
}
