package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

/**
 * 나라장터 inclsnLcns group 하나를 검증해 얻은 업종 간 허용 관계다.
 */
data class NaraIndustryInclusionRelation(
    val sequenceNo: Int,
    val sourceIndustryCode: String,
    val sourceIndustryName: String,
    val includedIndustryCode: String,
    val includedIndustryName: String,
)

/**
 * inclsnLcns 전체 문자열의 파싱 결과다. errorMessage가 있으면 관계 목록은 비어 있다.
 */
data class NaraIndustryInclusionRelationParseResult(
    val relations: List<NaraIndustryInclusionRelation>,
    val errorMessage: String?,
) {
    val isSuccess: Boolean = errorMessage == null

    companion object {
        fun success(relations: List<NaraIndustryInclusionRelation>): NaraIndustryInclusionRelationParseResult =
            NaraIndustryInclusionRelationParseResult(relations = relations, errorMessage = null)

        fun failure(message: String): NaraIndustryInclusionRelationParseResult =
            NaraIndustryInclusionRelationParseResult(relations = emptyList(), errorMessage = message)
    }
}
