package kr.co.mate.mate_api.application.port.input.bid.adminnotice.list

/** 관리자 공고 목록에 공개 공고 결과와 운영 metadata를 결합하는 조회 진입점이다. */
fun interface AdminBidNoticeListQueryUseCase {
    fun getBidNotices(query: AdminBidNoticeListQuery): AdminBidNoticeListResult
}
