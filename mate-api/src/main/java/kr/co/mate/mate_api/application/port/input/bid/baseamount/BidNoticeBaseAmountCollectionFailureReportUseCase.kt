package kr.co.mate.mate_api.application.port.input.bid.baseamount

/** 나라장터 단건 호출의 최종 기술 실패를 멱등하게 기록한다. */
fun interface BidNoticeBaseAmountCollectionFailureReportUseCase {
    fun report(command: BidNoticeBaseAmountCollectionFailureReportCommand): BidNoticeBaseAmountCollectionFailureReportResult
}
