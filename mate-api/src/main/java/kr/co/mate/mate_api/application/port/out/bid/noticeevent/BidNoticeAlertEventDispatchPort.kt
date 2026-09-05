package kr.co.mate.mate_api.application.port.out.bid.noticeevent

import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventDispatchCommand
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.result.BidNoticeAlertEventDispatchResult

/** 공개된 공고의 미전달 사건을 현재 유효한 등록 계정의 알림으로 저장한다. */
fun interface BidNoticeAlertEventDispatchPort {
    /**
     * 대상 공고와 사건, 계정별 등록 상태를 정해진 순서로 확인하고 알림 저장과 사건 완료를 함께 처리한다.
     * 활성·미삭제 계정 여부는 수신자를 확정하는 조회 시점의 값을 따른다. 그 전에 비활성화된 계정은 제외하지만,
     * 조회가 끝난 뒤 동시에 비활성화되면 이미 진행 중인 알림은 저장될 수 있다.
     *
     * @param command 공개 여부를 확인할 공고 ID와 실제 알림 생성 시각
     * @return 수신자 유무와 관계없이 이번 처리에서 전달 완료한 사건 수
     * @throws IllegalStateException 저장 행 수가 예상과 다르거나 지원하지 않는 사건 종류가 있을 때
     */
    fun dispatch(command: BidNoticeAlertEventDispatchCommand): BidNoticeAlertEventDispatchResult
}
