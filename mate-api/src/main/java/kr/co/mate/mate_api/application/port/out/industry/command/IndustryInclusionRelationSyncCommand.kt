package kr.co.mate.mate_api.application.port.out.industry.command

/**
 * 실제 제한 업종 하나에서 이번 원문이 관측한 허용 관계를 전달한다. 빈 목록은 삭제 지시가 아니다.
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
