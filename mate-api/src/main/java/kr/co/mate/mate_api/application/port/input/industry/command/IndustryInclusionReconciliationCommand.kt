package kr.co.mate.mate_api.application.port.input.industry.command

/** 업종 포함 관계 보강 범위와 다음 cursor를 지정한다. */
data class IndustryInclusionReconciliationCommand(
    val afterRequirementId: Long?,
    val limit: Int,
)
