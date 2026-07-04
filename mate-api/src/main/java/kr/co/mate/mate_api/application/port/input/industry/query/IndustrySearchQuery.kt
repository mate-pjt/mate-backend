package kr.co.mate.mate_api.application.port.input.industry.query

/**
 * 사용자 업종 필터에서 업종 목록을 조회할 때 사용하는 검색 조건이다.
 *
 * categoryCode가 없으면 화면의 `전체` 선택으로 보고 전체 active 업종을 조회한다.
 * keyword가 있으면 현재 선택된 대분류 범위 안에서 업종명을 contains 방식으로 검색한다.
 */
data class IndustrySearchQuery(
    val categoryCode: String?,
    val keyword: String?,
)
