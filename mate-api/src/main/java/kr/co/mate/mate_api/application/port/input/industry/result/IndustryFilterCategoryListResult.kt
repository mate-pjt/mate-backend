package kr.co.mate.mate_api.application.port.input.industry.result

/**
 * 사용자 업종 필터 화면에 보여줄 Mate 대분류 목록 결과다.
 */
data class IndustryFilterCategoryListResult(
    val categories: List<IndustryFilterCategoryResult>,
)

/**
 * 사용자 업종 필터 화면에 보여줄 Mate 대분류 한 건이다.
 *
 * industryCount는 해당 대분류에 노출되는 active 업종 수이며,
 * 한 업종이 여러 대분류에 매핑되면 각 대분류 count에 각각 포함된다.
 */
data class IndustryFilterCategoryResult(
    val code: String,
    val name: String,
    val displayMode: String,
    val sortOrder: Int,
    val industryCount: Long,
)
