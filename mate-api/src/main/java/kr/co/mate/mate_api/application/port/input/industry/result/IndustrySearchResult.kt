package kr.co.mate.mate_api.application.port.input.industry.result

/**
 * 사용자 업종 필터 화면에 보여줄 업종 목록 조회 결과다.
 *
 * 필터 패널은 page 이동보다 가나다순 스크롤 탐색이 자연스러우므로 pagination metadata를 두지 않는다.
 */
data class IndustrySearchResult(
    val items: List<IndustrySearchItemResult>,
    val totalCount: Int,
)

/**
 * 사용자 업종 필터 화면에서 선택 가능한 업종 한 건이다.
 */
data class IndustrySearchItemResult(
    val industryId: Long,
    val code: String,
    val name: String,
    val classificationCode: String?,
    val classificationName: String?,
    val categoryCodes: List<String>,
)
