package kr.co.mate.mate_api.application.port.out.bid.noticeevent

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventCommitCommand
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventRecordingContext

/** 공고 사건 판단에 필요한 저장값을 읽고, 확정한 이전 공고 관계와 사건을 함께 기록한다. */
interface BidNoticeAlertEventRecordingPort {
    /**
     * 공고 저장 전에 관련 번호의 처리 순서를 확보하고, 이후 관계 판단에 필요한 기존 공고를 ID가 작은 순서로 잠근다.
     *
     * @param sourceNotices 이번 공고 목록 원문에서 검증을 마치고 곧 저장할 공고 값
     * @throws IllegalArgumentException 같은 요청 안에 공고번호와 차수가 같은 값이 중복되어 잠금 범위를 결정할 수 없을 때
     */
    fun prepareForNoticeUpsert(sourceNotices: List<BidNoticeUpsertCommand>)

    /**
     * 이번에 실제 반영된 공고와 그 공고번호로 이전 공고를 새로 찾을 수 있는 재공고를 읽는다.
     *
     * @param appliedNoticeKeys 이번 원문 처리에서 새로 저장되거나 최신 값으로 갱신된 공고 식별자
     * @param appliedNoticeNumbers 늦게 수집된 이전 공고를 찾는 범위를 제한할 실제 반영 공고번호
     * @return 사건 대상 공고와 이전 공고 후보. 실제 반영된 공고가 없으면 모두 비어 있고,
     * 삭제된 공고는 포함하지 않는다.
     */
    fun loadContext(
        appliedNoticeKeys: Set<BidNoticeSourceKey>,
        appliedNoticeNumbers: Set<String>,
    ): BidNoticeAlertEventRecordingContext

    /**
     * 선택된 공고가 삭제되지 않았는지 ID 순서로 확인한 뒤 비어 있는 이전 공고 관계와 새로운 사건을 함께 기록한다.
     *
     * 이미 같은 관계와 사건이 있으면 기존 값을 유지한다.
     * 같은 사건 식별값이 다른 공고나 표시 내용을 가리키면 실패한다.
     *
     * @param recording 업무 규칙에 따라 확정한 이전 공고 관계와 새로 기록할 사건 목록
     * @throws IllegalStateException 참조 공고가 삭제됐거나 기존 관계·사건이 새 내용과 모순될 때
     */
    fun commit(recording: BidNoticeAlertEventCommitCommand)
}
