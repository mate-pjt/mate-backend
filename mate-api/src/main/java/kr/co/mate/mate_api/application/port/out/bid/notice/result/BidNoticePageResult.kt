package kr.co.mate.mate_api.application.port.out.bid.notice.result

/**
 * Persistence adapter가 반환하는 목록 page 결과다.
 *
 * Service mapper가 이 타입을 use case result로 변환한다.
 */
data class BidNoticePageResult(
    val items: List<BidNoticeSummaryReadModel>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
)
