package kr.co.mate.mate_api.application.port.out.bid.notice.query

import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import java.time.LocalDate

/**
 * 목록 조회 persistence port 입력이다.
 *
 * Service의 list query가 이 타입으로 변환되고, jOOQ adapter는 이 조건으로 count query와 page query를 만든다.
 */
data class BidNoticePageQuery(
    val keyword: String?,
    val bidCloseFrom: LocalDate?,
    val bidCloseTo: LocalDate?,
    val page: Int,
    val size: Int,
    val sort: BidNoticeListSort,
) {
    /**
     * jOOQ page query에 사용할 offset이다.
     *
     * Web request 단계에서 overflow-sized page/size 조합을 먼저 거부한다.
     */
    val offset: Int
        get() = page * size
}
