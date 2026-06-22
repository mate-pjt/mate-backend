package kr.co.mate.mate_api.domain.bid.repository

import kr.co.mate.mate_api.domain.bid.entity.BidNotice

interface BidNoticeRepository {
    fun findByBidNtceNoAndBidNtceOrd(
        bidNtceNo: String,
        bidNtceOrd: String,
    ): BidNotice?

    fun findByBidNtceNoIn(bidNtceNos: List<String>): List<BidNotice>

    fun findByBidNtceNoInAndBidNtceOrdIn(
        bidNtceNos: List<String>,
        bidNtceOrds: List<String>,
    ): List<BidNotice>

    fun upsertAll(commands: List<BidNoticeUpsertCommand>): BidNoticeUpsertResult
}
