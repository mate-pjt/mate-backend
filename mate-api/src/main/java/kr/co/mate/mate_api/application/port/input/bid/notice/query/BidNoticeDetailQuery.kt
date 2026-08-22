package kr.co.mate.mate_api.application.port.input.bid.notice.query

/**
 * 공고 상세 조회 use case 입력이다.
 *
 * 내부 DB id와 선택적인 입찰분류번호로 단건 공고의 표시 범위를 찾는다.
 */
data class BidNoticeDetailQuery(
    val id: Long,
    val bidClsfcNo: String? = null,
)
