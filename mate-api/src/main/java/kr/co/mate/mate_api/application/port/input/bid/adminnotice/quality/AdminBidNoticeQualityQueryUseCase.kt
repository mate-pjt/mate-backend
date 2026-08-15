package kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality

/** 공고의 현재 유효 facts로 deterministic 품질 이슈를 조회한다. */
fun interface AdminBidNoticeQualityQueryUseCase {
    fun getQualityIssues(query: AdminBidNoticeQualityQuery): AdminBidNoticeQualityResult
}
