package kr.co.mate.mate_api.application.service.bid.bidresult

/** Backend가 발급한 direct target seed에서 page별 전역 requestKey를 만든다. */
object BidNoticeResultRequestKey {
    fun page(
        directRequestKey: String,
        pageNo: Int,
    ): String = "$directRequestKey:page=$pageNo"
}
