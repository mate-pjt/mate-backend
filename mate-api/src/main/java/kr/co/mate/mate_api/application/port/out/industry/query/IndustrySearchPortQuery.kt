package kr.co.mate.mate_api.application.port.out.industry.query

/**
 * 업종 필터 조회 SQL에 전달할 persistence 검색 조건이다.
 *
 * service에서 blank 값을 null로 정리한 뒤 adapter로 넘긴다.
 */
data class IndustrySearchPortQuery(
    val categoryCode: String?,
    val keyword: String?,
)
