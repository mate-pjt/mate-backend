package kr.co.mate.mate_api.application.port.out.bid.bidnoticelist

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult

interface BidNoticeListSourcePayloadPort {
    fun insertIfAbsent(command: BidNoticeListSourcePayloadInsertCommand): BidNoticeListSourcePayloadResult

    fun findByProcessingJobId(processingJobId: Long): BidNoticeListSourcePayloadResult?
}
