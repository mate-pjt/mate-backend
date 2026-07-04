package kr.co.mate.mate_api.application.port.out.industry.result

/**
 * DB에서 조회한 사용자 필터용 Mate 업종 대분류 read model이다.
 */
data class IndustryFilterCategoryReadModel(
    val code: String,
    val name: String,
    val displayMode: String,
    val sortOrder: Int,
    val industryCount: Long,
)
