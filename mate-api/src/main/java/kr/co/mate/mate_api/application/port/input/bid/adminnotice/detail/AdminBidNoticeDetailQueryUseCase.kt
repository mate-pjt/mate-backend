package kr.co.mate.mate_api.application.port.input.bid.adminnotice.detail

import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.global.exception.MateException

/** 관리자 화면이 사용자 공개 여부와 관계없이 공고 상세를 읽을 때 사용하는 계약이다. */
fun interface AdminBidNoticeDetailQueryUseCase {
    /**
     * 삭제되지 않은 공고의 상세 화면 내용을 조회한다.
     *
     * 사용자에게 아직 공개되지 않은 공고도 수집 상태를 확인해야 하므로 공개 여부로 차단하지 않는다.
     *
     * @param query 조회할 내부 공고 ID와, 물품·용역 공고에서 선택한 분류번호가 있다면 그 값
     * @return 관리자 화면에 표시할 공고 상세와 검증된 분류 선택
     * @throws MateException 공고가 없거나 삭제됐거나 선택한 분류가 해당 공고에 없는 경우
     */
    fun getAdminBidNotice(query: BidNoticeDetailQuery): BidNoticeDetailResult
}
