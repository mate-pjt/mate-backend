package kr.co.mate.mate_api.application.port.out.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultOtherWinner
import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultExecutionKey
import java.time.OffsetDateTime

/** 한 결과에서 대표 낙찰자와 함께 낙찰된 나머지 업체를 저장한다. */
interface BidNoticeResultOtherWinnerPort {
    /**
     * 대표 낙찰자를 반영한 것과 같은 transaction에서 나머지 업체를 통째로 바꾼다.
     * 낙찰자가 한 곳으로 정정되면 [winners]를 비워 이전 업체가 남지 않게 한다.
     */
    fun replace(
        resultKey: BidNoticeResultExecutionKey,
        winners: List<BidNoticeResultOtherWinner>,
        observedAt: OffsetDateTime,
    )
}
