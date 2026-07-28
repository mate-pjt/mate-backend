package kr.co.mate.mate_api.application.port.input.bid.baseamount

/** 기초금액 또는 A 단건 재확인 대상을 조회하는 조건이다. */
data class BidNoticeBaseAmountCollectionTargetQuery(
    val limit: Int,
) {
    companion object {
        const val DEFAULT_LIMIT = 100
        const val MAX_LIMIT = 1000
    }
}
