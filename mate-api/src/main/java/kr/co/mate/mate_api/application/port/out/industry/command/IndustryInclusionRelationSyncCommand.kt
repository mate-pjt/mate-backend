package kr.co.mate.mate_api.application.port.out.industry.command

/**
 * 기준 업종 하나의 현재 허용 관계 전체 집합을 persistence adapter에 전달한다.
 */
data class IndustryInclusionRelationSyncCommand(
    val sourceIndustryCode: String,
    val relations: List<IndustryInclusionRelationSaveCommand>,
)

/**
 * 허용 관계 한 건의 저장 값이다.
 */
data class IndustryInclusionRelationSaveCommand(
    val sequenceNo: Int,
    val includedIndustryCode: String,
    val includedIndustryName: String,
)
