package kr.co.mate.mate_api.application.port.out.bid.noticeevent

import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventRecord
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeCompletedResultFact

/** 처음 공개된 개찰 결과와 공고를 읽고 결과별 사건을 원장에 기록한다. */
interface BidNoticeResultAlertEventRecordingPort {
    /**
     * 이번 처리에서 처음 공개됐다고 판정한 결과와 삭제되지 않은 공고를 함께 읽는다.
     *
     * @param resultIds 공고·분류번호·재입찰번호별로 처음 공개된 결과 실행 ID
     * @return 결과 ID, 해당 공고 ID와 공고명. 입력이 비면 빈 목록이다.
     */
    fun loadCompletedResults(resultIds: Set<Long>): List<BidNoticeCompletedResultFact>

    /**
     * 결과별 사건을 저장하며 같은 사건을 다시 처리하면 기존 내용을 유지한다.
     *
     * @param events 결과 실행, 공고와 사용자에게 보여줄 내용을 확정한 사건 목록
     * @throws IllegalStateException 같은 사건 식별값이 다른 결과나 표시 내용을 가리킬 때
     */
    fun recordEvents(events: List<BidNoticeAlertEventRecord>)
}
