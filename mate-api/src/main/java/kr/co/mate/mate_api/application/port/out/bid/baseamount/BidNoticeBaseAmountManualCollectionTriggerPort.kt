package kr.co.mate.mate_api.application.port.out.bid.baseamount

/** commit된 수동 수집 요청을 Airflow DAG 실행으로 제출하는 output port다. */
fun interface BidNoticeBaseAmountManualCollectionTriggerPort {
    fun trigger(requestId: Long)
}
