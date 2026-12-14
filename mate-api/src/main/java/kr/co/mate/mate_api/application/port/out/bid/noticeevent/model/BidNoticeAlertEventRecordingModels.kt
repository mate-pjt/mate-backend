package kr.co.mate.mate_api.application.port.out.bid.noticeevent.model

import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import java.time.OffsetDateTime

/**
 * 이전 공고를 선택하거나 알림 표시 내용을 만들 때 사용하는 삭제되지 않은 공고의 저장값이다.
 *
 * @property id 공고 내부 ID
 * @property key 나라장터 공고번호와 원문 차수를 함께 묶은 식별값
 * @property noticeName 알림 본문에 사용할 공고명
 * @property noticePublishedAt 재공고보다 먼저 게시된 공고인지 판단할 게시 시각
 * @property isReannouncement 원문으로 확인해 누적 보존한 재공고 여부
 * @property previousBidNoticeNo 원문이 명시한 이전 공고번호. 없으면 같은 공고번호의 이전 숫자 차수를 찾는다.
 * @property previousBidNoticeId 이미 연결된 이전 공고 ID. 비어 있을 때만 관계를 새로 찾는다.
 */
data class BidNoticeEventNoticeFact(
    val id: Long,
    val key: BidNoticeSourceKey,
    val noticeName: String,
    val noticePublishedAt: OffsetDateTime?,
    val isReannouncement: Boolean,
    val previousBidNoticeNo: String?,
    val previousBidNoticeId: Long?,
)

/**
 * 이번 처리에서 사건을 확인할 공고와 이전 공고로 선택할 수 있는 후보를 구분한 조회 결과다.
 *
 * @property targetNotices 실제 반영된 공고와 이번 공고번호 수집으로 관계를 다시 확인할 재공고
 * @property previousNoticeCandidates 정확한 이전 공고번호 또는 더 작은 숫자 차수 조건을 확인할 공고
 */
data class BidNoticeAlertEventRecordingContext(
    val targetNotices: List<BidNoticeEventNoticeFact>,
    val previousNoticeCandidates: List<BidNoticeEventNoticeFact>,
)

/**
 * 공고 목록이나 개찰 결과를 실제 반영한 뒤 기록하는 알림 사건의 종류다.
 *
 * @property title 사건을 처음 저장할 때 확정하는 받은 소식 제목
 */
enum class BidNoticeAlertEventType(
    val title: String,
) {
    CORRECTED("입찰공고가 정정되었습니다"),
    CANCELLED("입찰공고가 취소되었습니다"),
    REANNOUNCED("입찰공고가 재공고되었습니다"),
    RESULT_COMPLETED("개찰 결과가 공개되었습니다"),
}

/**
 * 처음 공개된 개찰 결과의 알림 내용을 만들 때 사용하는 삭제되지 않은 결과와 공고의 저장값이다.
 *
 * @property resultId 공고·분류번호·재입찰번호로 구분되는 결과 실행 ID
 * @property bidNoticeId 결과가 속하고 알림 이동 대상이 되는 공고 ID
 * @property noticeName 알림 본문에 사용할 공고명
 */
data class BidNoticeCompletedResultFact(
    val resultId: Long,
    val bidNoticeId: Long,
    val noticeName: String,
)
