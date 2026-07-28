package kr.co.mate.mate_api.application.port.input.bid.baseamount

fun interface BidNoticeBaseAmountCollectionTargetUseCase {
    fun getTargets(query: BidNoticeBaseAmountCollectionTargetQuery): BidNoticeBaseAmountCollectionTargetResult
}
