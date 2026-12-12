package kr.co.mate.mate_api.application.port.out.bid.noticeevent.command

import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventType
import java.time.OffsetDateTime

/**
 * 아직 이전 공고가 연결되지 않은 재공고에 저장할 관계다.
 *
 * @property targetBidNoticeId 새로 게시된 재공고 ID
 * @property previousBidNoticeId 해당 재공고의 알림 수신 기준이 되는 이전 공고 ID
 */
data class BidNoticeReannouncementRelation(
    val targetBidNoticeId: Long,
    val previousBidNoticeId: Long,
)

/**
 * 한 번 발생한 공고 사건을 저장하는 데 필요한 공고, 표시 내용과 시각이다.
 *
 * @property eventType 정정, 취소, 재공고 또는 개찰 결과 공개 중 저장할 사건 종류
 * @property followedBidNoticeId 사건 당시 알림 등록자를 찾을 공고 ID
 * @property targetBidNoticeId 사용자가 알림을 눌렀을 때 열 공고 ID
 * @property deduplicationKey 같은 사건을 다시 처리해도 한 번만 저장하기 위한 결정적 식별값
 * @property sourceOccurredAt 정정·취소·재공고의 원문 발생 시각 또는 결과를 처음 공개 상태로 반영한 서버 시각
 * @property detectedAt 우리 서버가 사건을 처음 받아들여 알림 등록 자격을 나누는 시각
 * @property titleSnapshot 사건을 기록할 때 확정한 알림 제목
 * @property bodySnapshot 사건을 기록할 때 확정한 알림 본문
 * @property actionPathSnapshot 사용자가 알림을 눌렀을 때 이동할 앱 내부 절대 경로
 * @property bidNoticeResultId 개찰 결과 공개 사건의 결과 실행 ID. 정정·취소·재공고에서는 비어 있다.
 */
data class BidNoticeAlertEventRecord(
    val eventType: BidNoticeAlertEventType,
    val followedBidNoticeId: Long,
    val targetBidNoticeId: Long,
    val deduplicationKey: String,
    val sourceOccurredAt: OffsetDateTime,
    val detectedAt: OffsetDateTime,
    val titleSnapshot: String,
    val bodySnapshot: String,
    val actionPathSnapshot: String,
    val bidNoticeResultId: Long? = null,
)

/**
 * 한 작업에서 함께 확정할 재공고 관계와 공고 알림 사건이다.
 *
 * @property reannouncementRelations 아직 연결되지 않은 재공고와 이전 공고의 관계
 * @property events 정정·취소·재공고 판단을 마쳐 기록할 사건 목록
 */
data class BidNoticeAlertEventCommitCommand(
    val reannouncementRelations: List<BidNoticeReannouncementRelation>,
    val events: List<BidNoticeAlertEventRecord>,
)
