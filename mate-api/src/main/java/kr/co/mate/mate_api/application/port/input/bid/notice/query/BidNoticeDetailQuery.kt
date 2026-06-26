package kr.co.mate.mate_api.application.port.input.bid.notice.query

/**
 * 공고 상세 조회 use case 입력이다.
 *
 * 1차 상세 API는 내부 DB id로 단건 공고를 찾는다.
 */
data class BidNoticeDetailQuery(
    val id: Long,
)
