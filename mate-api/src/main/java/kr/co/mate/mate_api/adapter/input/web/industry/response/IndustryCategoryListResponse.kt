package kr.co.mate.mate_api.adapter.input.web.industry.response

import io.swagger.v3.oas.annotations.media.Schema

/**
 * 업종 대분류 목록 조회 API의 최상위 data payload다.
 */
@Schema(description = "업종 대분류 목록 조회 결과")
data class IndustryCategoryListResponse(
    @field:Schema(description = "업종 대분류 목록")
    val categories: List<IndustryCategoryResponse>,
)

/**
 * 사용자 업종 필터에 표시할 Mate 대분류 한 건이다.
 */
@Schema(description = "업종 대분류")
data class IndustryCategoryResponse(
    @field:Schema(description = "Mate 업종 대분류 코드", example = "ELECTRIC_COMM_FIRE")
    val code: String,
    @field:Schema(description = "Mate 업종 대분류명", example = "전기/통신/소방")
    val name: String,
    @field:Schema(description = "화면 노출 방식", example = "VISIBLE", allowableValues = ["VISIBLE", "SEARCH_ONLY"])
    val displayMode: String,
    @field:Schema(description = "노출 정렬 순서", example = "3")
    val sortOrder: Int,
    @field:Schema(description = "해당 대분류에 노출되는 active 업종 수", example = "128")
    val industryCount: Long,
)
