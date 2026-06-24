package kr.co.mate.mate_api.application.port.out.bid.notice

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeUpsertResult
import kr.co.mate.mate_api.domain.bid.entity.BidNotice

interface BidNoticePersistencePort {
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
