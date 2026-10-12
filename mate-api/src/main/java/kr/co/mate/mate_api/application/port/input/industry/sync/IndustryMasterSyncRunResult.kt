package kr.co.mate.mate_api.application.port.input.industry.sync

/** 같은 등록 key는 최초 회차와 당시 적용 baseline을 반환한다. null baseline은 첫 전체·부분 게시 이전이다. */
data class IndustryMasterSyncRunRegistrationResult(
    val syncRunId: Long,
    val producerRunKey: String,
    val previousAppliedRunId: Long?,
)

/** 한 DB snapshot의 회차 상태. 아직 정하지 않은 metadata/최종 성과는 실제 0과 구분해 null로 남긴다. */
data class IndustryMasterSyncRunResult(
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
    /** 채택한 고유 방향 관계 수. 미검산·기본/DB 차단·과거 v2 결과는 미상이므로 null이다. */
    val acceptedRelationPairCount: Int? = null,
)
