package kr.co.mate.mate_api.application.port.input.industry.command

/**
 * 업종 원문 한 건에서 검증된 업종 마스터와 허용 관계를 함께 확정하는 요청이다.
 */
data class IndustryMasterSourcePayloadNormalizationCommand(
    val sourcePayloadId: Long,
    val items: List<IndustryMasterSourcePayloadNormalizationItem>,
)

/**
 * 기준 업종 하나와 해당 업종의 현재 허용 관계 전체 집합이다.
 *
 * inclusionRelations가 비어 있으면 기존 active 관계를 모두 비활성화해야 한다.
 */
data class IndustryMasterSourcePayloadNormalizationItem(
    val industry: IndustryMasterUpsertCommand,
    val inclusionRelations: List<IndustryInclusionRelationUpsertCommand>,
)

/**
 * 검증된 inclsnLcns 관계를 application transaction에 전달하는 값이다.
 */
data class IndustryInclusionRelationUpsertCommand(
    val sequenceNo: Int,
    val includedIndustryCode: String,
    val includedIndustryName: String,
)
