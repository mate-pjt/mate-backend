package kr.co.mate.mate_api.application.port.out.bid.notice.query

/**
 * 상세 조회 persistence port 입력이다.
 *
 * 현재는 내부 id 단건 조회만 표현한다.
 */
data class BidNoticeDetailQuery(
    val id: Long,
)
