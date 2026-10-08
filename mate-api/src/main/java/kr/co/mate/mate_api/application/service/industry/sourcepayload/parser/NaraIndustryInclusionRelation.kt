package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

/** 나라장터의 제한 업종 → 허용 업종 관측. 순번은 업무 식별자가 아닌 item 안의 표시 위치다. */
data class NaraIndustryInclusionRelation(
    val sequenceNo: Int,
    val sourceIndustryCode: String,
    val sourceIndustryName: String,
    val includedIndustryCode: String,
    val includedIndustryName: String,
)

/** 관계가 보류되면 relations는 비어 있고 failures로 정상 빈 관측과 구분한다. */
data class NaraIndustryInclusionRelationParseResult(
    val relations: List<NaraIndustryInclusionRelation>,
    val errorMessage: String?,
    val failures: List<NaraIndustryRelationFailure> = emptyList(),
    val resolvedNameCount: Int = 0,
    val groupIndexes: Map<Pair<String, String>, Int> = emptyMap(),
) {
    val isSuccess: Boolean = errorMessage == null

    companion object {
        /**
         * 검증된 관계를 반환한다.
         * @param relations 중복을 합친 관측. empty는 정상 관계 없음이다.
         * @return 오류 없는 관계 해석 결과
         */
        fun success(relations: List<NaraIndustryInclusionRelation>): NaraIndustryInclusionRelationParseResult =
            NaraIndustryInclusionRelationParseResult(relations, null)

        /**
         * 부분 관계가 완전한 집합으로 저장되지 않도록 전체 관측을 보류한다.
         * @param message 원문을 포함하지 않는 고정 사유
         * @return 관계가 없는 실패 결과
         */
        fun failure(message: String): NaraIndustryInclusionRelationParseResult =
            NaraIndustryInclusionRelationParseResult(emptyList(), message)
    }
}

/** 그룹 위치와 필드 분류로만 표현한 관계 오류. 이름 두 개가 비면 각각의 토큰 위치를 남긴다. */
data class NaraIndustryRelationFailure(
    val groupIndex: Int?,
    val code: NaraIndustryMasterParseErrorCode,
    val field: String,
)
