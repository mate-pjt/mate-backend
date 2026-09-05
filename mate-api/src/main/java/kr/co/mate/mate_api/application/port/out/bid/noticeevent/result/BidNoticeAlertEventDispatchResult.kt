package kr.co.mate.mate_api.application.port.out.bid.noticeevent.result

/**
 * 공개 공고에 속한 사건을 계정 알림으로 전달한 결과다.
 *
 * @property dispatchedEventCount 수신자 유무와 관계없이 전달 완료 시각을 기록한 사건 수
 */
data class BidNoticeAlertEventDispatchResult(
    val dispatchedEventCount: Int,
)
