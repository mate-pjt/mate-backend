package kr.co.mate.mate_api.application.port.input.bid.adminnotice.management

/** 공고 한 건의 현재 운영 요약을 조회한다. */
fun interface AdminBidNoticeManagementQueryUseCase {
    /**
     * 관리자에게만 제공되는 공고의 사용자 공개 여부와 수집·품질 상태를 조회한다.
     *
     * @param query 조회할 공고 ID
     * @return 공개 전 공고도 포함한 현재 관리자 표시 정보
     * @throws kr.co.mate.mate_api.global.exception.MateException 공고 ID가 올바르지 않거나 공고가 없는 경우
     */
    fun getManagementSummary(query: AdminBidNoticeManagementQuery): AdminBidNoticeManagementResult
}
