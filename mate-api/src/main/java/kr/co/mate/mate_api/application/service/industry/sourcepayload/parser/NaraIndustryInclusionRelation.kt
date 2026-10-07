package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

/**
 * 나라장터 inclsnLcns의 제한(source) 업종 → 허용(included) 업종 관측이다. 순번은 item 안의 위치다.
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
        /**
         * 검증이 끝난 관계 목록으로 정상 결과를 만든다.
         * @param relations 같은 제한·허용 쌍을 합친 목록. empty는 관계 관측 없음이다.
         * @return 오류가 없는 파싱 결과
         */
        fun success(relations: List<NaraIndustryInclusionRelation>): NaraIndustryInclusionRelationParseResult =
            NaraIndustryInclusionRelationParseResult(relations = relations, errorMessage = null)

        /**
         * 관계 원문 전체를 거절해 부분 결과가 저장되지 않게 한다.
         * @param message 원문·이름을 포함하지 않는 안전한 실패 사유
         * @return 관계 목록이 비어 있는 실패 결과
         */
        fun failure(message: String): NaraIndustryInclusionRelationParseResult =
            NaraIndustryInclusionRelationParseResult(relations = emptyList(), errorMessage = message)
    }
}
