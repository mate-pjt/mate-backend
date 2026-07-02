package kr.co.mate.mate_api.application.port.input.industry.result

/**
 * Mate 업종 대분류를 use case 호출자에게 반환할 때 사용하는 값이다.
 *
 * 대분류는 나라장터 공식 분류가 아니라 화면에서 업종을 찾기 쉽게 돕는 UX용 분류다.
 */
data class IndustryCategoryResult(
    val code: String,
    val name: String,
    /** VISIBLE, SEARCH_ONLY, HIDDEN_SEARCH 중 하나이며 화면 노출 우선순위를 나타낸다. */
    val displayMode: String,
    val sortOrder: Int,
    val isActive: Boolean,
)
