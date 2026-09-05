package kr.co.mate.mate_api.application.port.out.bid.noticeevent.command

import java.time.OffsetDateTime

/**
 * 현재 공개된 공고에서 아직 전달하지 않은 사건을 계정 알림으로 만드는 입력이다.
 *
 * @property targetBidNoticeIds 이번 처리에서 공개 여부를 확인할 사건 대상 공고 ID
 * @property dispatchedAt 계정 알림 생성 시각과 사건 전달 완료 시각에 함께 사용할 서버 시각
 */
data class BidNoticeAlertEventDispatchCommand(
    val targetBidNoticeIds: Set<Long>,
    val dispatchedAt: OffsetDateTime,
)
