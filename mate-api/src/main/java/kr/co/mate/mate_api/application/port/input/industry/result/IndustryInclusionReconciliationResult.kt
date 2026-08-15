package kr.co.mate.mate_api.application.port.input.industry.result

/** 한 번의 bounded 보강 요청에서 실제 처리한 범위와 다음 cursor를 제공한다. */
data class IndustryInclusionReconciliationResult(
    val processedRequirementCount: Int,
    val updatedSnapshotCount: Int,
    val nextRequirementId: Long?,
    val hasMore: Boolean,
)
