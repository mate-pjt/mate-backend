package kr.co.mate.mate_api.adapter.input.web.industry.response

import com.fasterxml.jackson.annotation.JsonInclude
import java.util.UUID

/** 성과 미상을 null로 명시한다. 원문·자유문·token은 외부에 직렬화하지 않는다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
data class IndustrySourcePayloadProcessingResponse(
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
    val relationPublicationStatus: String,
)

/** 복구 요청의 최초/중복 응답에서 같은 처리 시도를 식별한다. */
data class IndustrySourcePayloadReprocessResponse(
    val sourcePayloadId: Long,
    val processingJobId: Long,
    val priorProcessingJobId: Long,
    val reprocessKey: UUID,
    val duplicate: Boolean,
    val status: String,
)

/** 다음 페이지가 없으면 nextCursor 키를 null로 보낸다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
data class IndustrySourcePayloadFailuresResponse(
    val items: List<IndustryProcessingFailureResponse>,
    val nextCursor: Long?,
)

/** 실패는 위치·분류만 제공한다. 관계 전체 오류의 groupIndex는 null이다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
data class IndustryProcessingFailureResponse(
    val failureId: Long,
    val itemIndex: Int,
    val groupIndex: Int?,
    val scope: String,
    val errorCode: String,
    val errorField: String?,
)
