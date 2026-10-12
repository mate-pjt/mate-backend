package kr.co.mate.mate_api.adapter.input.web.industry.response

import com.fasterxml.jackson.annotation.JsonInclude
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunResult

/** baseline이 없는 첫 회차도 previousAppliedRunId 키를 명시 null로 응답한다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
data class IndustryMasterSyncRunRegistrationResponse(
    val syncRunId: Long,
    val producerRunKey: String,
    val previousAppliedRunId: Long?,
)

/** 초기·대기·차단·완료에서 모든 키를 유지하며 미확정 집계는 명시 null이다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
data class IndustryMasterSyncRunResponse(
    val syncRunId: Long,
    val producerRunKey: String,
    val runRevision: Long,
    val runStatus: String,
    val relationPublicationStatus: String,
    val totalCount: Int?,
    val expectedPageCount: Int?,
    val sourcePayloadCount: Int,
    val missingPageCount: Int?,
    val pendingPayloadCount: Int,
    val processedPayloadCount: Int,
    val partiallyProcessedPayloadCount: Int,
    val failedPayloadCount: Int,
    val finalUnresolvedItemCount: Int?,
    val finalDeferredRelationItemCount: Int?,
    val resolvedNameCount: Int?,
    val addedRelationCount: Int?,
    val updatedRelationCount: Int?,
    val deactivatedRelationCount: Int?,
    /** 채택한 방향 관계 수. 미검산/구이력도 키를 생략하지 않고 null로 직렬화한다. */
    val acceptedRelationPairCount: Int?,
)

/**
 * 회차 snapshot의 nullable 의미를 그대로 HTTP에 전달한다.
 * @receiver application이 검산한 한 snapshot
 * @return GET/completion이 공통으로 사용하는 응답
 */
fun IndustryMasterSyncRunResult.toResponse(): IndustryMasterSyncRunResponse =
    IndustryMasterSyncRunResponse(
        syncRunId = syncRunId,
        producerRunKey = producerRunKey,
        runRevision = runRevision,
        runStatus = runStatus,
        relationPublicationStatus = relationPublicationStatus,
        totalCount = totalCount,
        expectedPageCount = expectedPageCount,
        sourcePayloadCount = sourcePayloadCount,
        missingPageCount = missingPageCount,
        pendingPayloadCount = pendingPayloadCount,
        processedPayloadCount = processedPayloadCount,
        partiallyProcessedPayloadCount = partiallyProcessedPayloadCount,
        failedPayloadCount = failedPayloadCount,
        finalUnresolvedItemCount = finalUnresolvedItemCount,
        finalDeferredRelationItemCount = finalDeferredRelationItemCount,
        resolvedNameCount = resolvedNameCount,
        addedRelationCount = addedRelationCount,
        updatedRelationCount = updatedRelationCount,
        deactivatedRelationCount = deactivatedRelationCount,
        acceptedRelationPairCount = acceptedRelationPairCount,
    )
