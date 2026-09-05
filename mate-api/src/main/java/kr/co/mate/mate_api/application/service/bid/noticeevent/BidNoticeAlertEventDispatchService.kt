package kr.co.mate.mate_api.application.service.bid.noticeevent

import kr.co.mate.mate_api.application.port.out.bid.noticeevent.BidNoticeAlertEventDispatchPort
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventDispatchCommand
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.result.BidNoticeAlertEventDispatchResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 사건 생성이나 공고 공개와 같은 작업 안에서 보류 중인 공고 알림을 전달한다. */
@Service
class BidNoticeAlertEventDispatchService(
    private val dispatchPort: BidNoticeAlertEventDispatchPort,
    private val clock: Clock,
) {
    /**
     * 지정한 공고 중 현재 공개된 공고의 미전달 사건을 같은 작업 안에서 계정 알림으로 만든다.
     *
     * 알림 생성 시각은 한 번만 얻어 모든 계정 알림과 사건 완료 시각에 함께 사용한다.
     *
     * @param targetBidNoticeIds 이번 처리에서 사건 전달을 다시 확인할 공고 ID
     * @return 수신자 유무와 관계없이 전달 완료한 사건 수. 입력이 비면 0이다.
     * @throws org.springframework.transaction.IllegalTransactionStateException 호출 전에 데이터베이스 작업이 시작되지 않은 경우
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun dispatchPublishedNotices(targetBidNoticeIds: Set<Long>): BidNoticeAlertEventDispatchResult {
        if (targetBidNoticeIds.isEmpty()) return BidNoticeAlertEventDispatchResult(0)
        return dispatchPort.dispatch(
            BidNoticeAlertEventDispatchCommand(
                targetBidNoticeIds = targetBidNoticeIds,
                dispatchedAt = OffsetDateTime.now(clock),
            ),
        )
    }
}
