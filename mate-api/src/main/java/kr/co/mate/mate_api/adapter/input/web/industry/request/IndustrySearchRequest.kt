package kr.co.mate.mate_api.adapter.input.web.industry.request

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.industry.query.IndustrySearchQuery

/**
 * `GET /api/v1/industries`의 query parameter 묶음이다.
 *
 * categoryCode가 없으면 화면의 `전체` 선택으로 보고 전체 active 업종을 조회한다.
 */
@Schema(description = "업종 필터 목록 조회 조건")
data class IndustrySearchRequest(
    @field:Schema(description = "Mate 업종 대분류 코드. 없으면 전체 업종을 조회한다.", example = "ELECTRIC_COMM_FIRE")
    val categoryCode: String? = null,
    @field:Schema(description = "업종명 부분 검색어", example = "전기")
    val keyword: String? = null,
)

/**
 * Web request DTO를 업종 검색 use case query로 바꾼다.
 *
 * blank 정규화는 service에서도 수행하지만, controller 경계에서도 한 번 정리해 application 호출 값을 단순하게 만든다.
 */
fun IndustrySearchRequest.toQuery(): IndustrySearchQuery =
    IndustrySearchQuery(
        categoryCode = categoryCode.normalizeBlank(),
        keyword = keyword.normalizeBlank(),
    )

private fun String?.normalizeBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
