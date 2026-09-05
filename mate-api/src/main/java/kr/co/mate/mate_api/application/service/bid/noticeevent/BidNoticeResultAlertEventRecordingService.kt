package kr.co.mate.mate_api.application.service.bid.noticeevent

import kr.co.mate.mate_api.application.port.out.bid.noticeevent.BidNoticeResultAlertEventRecordingPort
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventRecord
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventType
import org.springframework.stereotype.Service
import java.time.OffsetDateTime

/** 처음 공개된 개찰 결과마다 공고 알림 사건을 하나씩 만들고 정정·재공고 판단과 분리해 기록한다. */
@Service
class BidNoticeResultAlertEventRecordingService(
    private val recordingPort: BidNoticeResultAlertEventRecordingPort,
    private val dispatchService: BidNoticeAlertEventDispatchService,
) {
    /**
     * 결과 저장 계층이 처음 공개했다고 판정한 실행만 결과별 사건으로 기록한다.
     *
     * 같은 결과의 후속 보강은 입력에 포함되지 않으며, 다시 전달된 같은 ID는 기존 사건을 유지해 재알림을 막는다.
     * 나라장터 시각은 사용하지 않고 서버가 실제 반영한 `recordedAt`을 발생 시각과 발견 시각에 함께 저장한다.
     *
     * @param resultIds 이번 처리에서 처음 공개 가능해진 공고·분류번호·재입찰번호별 결과 ID
     * @param recordedAt 우리 서버가 공개 가능한 상태를 실제 반영한 시각
     * @throws IllegalStateException 입력 결과나 공고를 찾지 못했거나 기존 사건·알림 저장 내용과 모순될 때
     */
    fun recordCompletedResults(
        resultIds: Set<Long>,
        recordedAt: OffsetDateTime,
    ) {
        if (resultIds.isEmpty()) return
        val completedResults = recordingPort.loadCompletedResults(resultIds)
        check(completedResults.map { it.resultId }.toSet() == resultIds) {
            "처음 공개된 결과 또는 결과가 속한 공고를 저장소에서 찾을 수 없습니다."
        }
        val events =
            completedResults.map { result ->
                BidNoticeAlertEventRecord(
                    eventType = BidNoticeAlertEventType.RESULT_COMPLETED,
                    followedBidNoticeId = result.bidNoticeId,
                    targetBidNoticeId = result.bidNoticeId,
                    deduplicationKey = "bid-notice:result-completed:${result.resultId}",
                    sourceOccurredAt = recordedAt,
                    detectedAt = recordedAt,
                    titleSnapshot = TITLE,
                    bodySnapshot = result.noticeName.take(MAX_BODY_LENGTH),
                    actionPathSnapshot = "/bid-notices/${result.bidNoticeId}",
                    bidNoticeResultId = result.resultId,
                )
            }
        // 결과별 사건을 먼저 확정한 뒤, 대상 공고가 공개된 경우 같은 작업에서 계정 알림까지 만든다.
        recordingPort.recordEvents(events)
        dispatchService.dispatchPublishedNotices(events.map { it.targetBidNoticeId }.toSet())
    }

    private companion object {
        private const val TITLE = "개찰 결과가 공개되었습니다"
        private const val MAX_BODY_LENGTH = 5000
    }
}
