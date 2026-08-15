package kr.co.mate.mate_api.adapter.input.web.industry.response

import kr.co.mate.mate_api.application.port.input.industry.result.IndustryInclusionReconciliationResult

/** 한 번의 업종 포함 관계 보강 결과와 다음 cursor를 반환한다. */
data class IndustryInclusionReconciliationResponse(
    val processedRequirementCount: Int,
    val updatedSnapshotCount: Int,
    val nextRequirementId: Long?,
    val hasMore: Boolean,
)

fun IndustryInclusionReconciliationResult.toResponse(): IndustryInclusionReconciliationResponse =
    IndustryInclusionReconciliationResponse(
        processedRequirementCount = processedRequirementCount,
        updatedSnapshotCount = updatedSnapshotCount,
        nextRequirementId = nextRequirementId,
        hasMore = hasMore,
    )
