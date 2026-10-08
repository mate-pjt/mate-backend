package kr.co.mate.mate_api.application.port.input.industry.sourcepayload

import java.util.UUID

/** raw·token·error 자유문을 포함하지 않는 현재 시도와 실제 성과다. known=false이면 성과는 모두 null이다. */
data class IndustrySourcePayloadProcessingResult(
    val sourcePayloadId: Long,
    val processingJobId: Long,
    val status: String,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val resultCountsKnown: Boolean,
    val savedMasterItemCount: Int?,
    val deferredRelationItemCount: Int?,
    val insertedMasterCount: Int?,
    val updatedMasterCount: Int?,
    val skippedDeletedMasterCount: Int?,
    val skippedStaleMasterCount: Int?,
    val relationPublicationStatus: String = "LEGACY_OBSERVATION_ONLY",
)

/** 명시 복구 결과. 상태는 응답 시점 공통 Job의 실제 상태다. */
data class IndustrySourcePayloadReprocessResult(
    val sourcePayloadId: Long,
    val processingJobId: Long,
    val priorProcessingJobId: Long,
    val reprocessKey: UUID,
    val duplicate: Boolean,
    val status: String,
)

/** 원문 위치만 반환하는 실패 목록. 다음 페이지가 없으면 nextCursor는 null이다. */
data class IndustrySourcePayloadFailuresResult(
    val items: List<IndustryProcessingFailureResult>,
    val nextCursor: Long?,
)

/** 공통 실패 조회의 한 항목이며 외부 자유문을 담지 않는다. */
data class IndustryProcessingFailureResult(
    val failureId: Long,
    val itemIndex: Int,
    val groupIndex: Int?,
    val scope: String,
    val errorCode: String,
    val errorField: String?,
)
