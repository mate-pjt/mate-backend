package kr.co.mate.mate_api.adapter.input.web.industry.response

import io.swagger.v3.oas.annotations.media.Schema

/**
 * 업종 목록/검색 조회 API의 최상위 data payload다.
 *
 * 필터 옵션은 page 이동이 아니라 가나다순 스크롤 탐색으로 사용하므로 pagination metadata를 두지 않는다.
 */
@Schema(description = "업종 목록/검색 조회 결과")
data class IndustrySearchResponse(
    @field:Schema(description = "업종 목록")
    val items: List<IndustryResponse>,
    @field:Schema(description = "조회된 업종 수", example = "42")
    val totalCount: Int,
)

/**
 * 사용자 업종 필터에서 선택할 수 있는 업종 한 건이다.
 */
@Schema(description = "업종 필터 옵션")
data class IndustryResponse(
    @field:Schema(description = "선택한 업종의 Mate 식별자", example = "42")
    val industryId: Long,
    @field:Schema(description = "나라장터 업종 코드", example = "0037")
    val code: String,
    @field:Schema(description = "업종명", example = "전기공사업")
    val name: String,
    @field:Schema(description = "나라장터 업종 분류 코드", example = "04")
    val classificationCode: String?,
    @field:Schema(description = "나라장터 업종 분류명", example = "전기/통신/소방")
    val classificationName: String?,
    @field:Schema(description = "이 업종이 노출되는 Mate 대분류 코드 목록", example = "[\"ELECTRIC_COMM_FIRE\"]")
    val categoryCodes: List<String>,
)
