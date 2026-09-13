package kr.co.mate.mate_api.application.port.out.bid.baseamount

/** commit된 수동 수집 요청을 Airflow DAG 실행으로 제출하는 output port다. */
fun interface BidNoticeBaseAmountManualCollectionTriggerPort {
    /**
     * 이미 commit된 요청을 외부 실행기로 제출한다. 비활성 환경에서는 외부 요청 없이 RT001로 거절한다.
     * @param requestId commit된 수동 수집 요청 식별자
     * @throws kr.co.mate.mate_api.global.exception.MateException 런타임에서 외부 실행을 금지한 경우
     */
    fun trigger(requestId: Long)
}
