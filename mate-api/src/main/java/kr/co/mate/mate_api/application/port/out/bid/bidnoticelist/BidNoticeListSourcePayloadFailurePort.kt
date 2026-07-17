package kr.co.mate.mate_api.application.port.out.bid.bidnoticelist

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadFailureSaveCommand

/** 공고 목록 원문의 항목별 파싱 실패를 멱등 저장하는 출력 포트다. */
fun interface BidNoticeListSourcePayloadFailurePort {
    fun saveFailures(commands: List<BidNoticeListSourcePayloadFailureSaveCommand>)
}
