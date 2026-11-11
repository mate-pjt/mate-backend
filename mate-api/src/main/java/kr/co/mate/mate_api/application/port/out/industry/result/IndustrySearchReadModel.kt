package kr.co.mate.mate_api.application.port.out.industry.result

/**
 * DB에서 조회한 사용자 필터용 업종 검색 결과 read model이다.
 */
data class IndustrySearchReadModel(
    val items: List<IndustrySearchItemReadModel>,
    val totalCount: Int,
)

/**
 * DB에서 조회한 사용자 필터용 업종 한 건이다.
 */
data class IndustrySearchItemReadModel(
    val industryId: Long,
    val code: String,
    val name: String,
    val classificationCode: String?,
    val classificationName: String?,
    val categoryCodes: List<String>,
)
