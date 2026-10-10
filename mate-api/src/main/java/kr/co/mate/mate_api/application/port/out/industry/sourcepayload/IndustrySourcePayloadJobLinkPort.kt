package kr.co.mate.mate_api.application.port.out.industry.sourcepayload

import java.time.OffsetDateTime
import java.util.UUID

/** 원문별 처리 이력을 공통 Job에 연결하며 업종 보조 성과만 소유한다. */
interface IndustrySourcePayloadJobLinkPort {
    /**
     * 한 Job의 실제 원문 소속을 읽는다.
     * @param jobId 공통 Job ID
     * @return 연결이 없으면 null. 과거 시도도 조회 가능하다.
     */
    fun findByJobId(jobId: Long): IndustrySourcePayloadJobLinkResult?

    /**
     * 한 원문의 명시 복구 key를 찾는다.
     * @param payloadId 불변 원문 ID
     * @param key 호출자가 고정한 복구 key
     * @return 같은 복구가 없으면 null
     */
    fun findByReprocessKey(
        payloadId: Long,
        key: UUID,
    ): IndustrySourcePayloadJobLinkResult?

    /**
     * 중복 복구 응답을 위해 기존 시도의 상태를 잠금 없이 읽는다.
     * @param jobId 재사용 key가 가리키는 공통 Job
     * @return Job이 없으면 null. 상태의 원본은 공통 Job이며 복제 저장하지 않는다.
     */
    fun findAttemptStatus(jobId: Long): String?

    /**
     * 공통 Job과 원문을 같은 TX에서 새 이력으로 연결한다.
     * @param command INITIAL 또는 REPROCESS의 원문·이전 Job·고정 파서 버전
     */
    fun insert(command: IndustrySourcePayloadJobLinkResult)

    /**
     * 현재 token finalizer가 계산한 보조 성과를 한 번만 저장한다.
     * @param jobId 잠근 공통 Job ID
     * @param result 실제 이번 TX의 성과. 과거 이관 미상은 호출하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 이미 성과가 확정됐거나 연결이 없으면 I014
     */
    fun saveResult(
        jobId: Long,
        result: IndustrySourcePayloadSavedCounts,
    )

    /**
     * 과거 실패 원문이 관계를 쓰지 않았다는 증거를 조회한다.
     * @param payloadId LEGACY 원문 ID
     * @return V59 cutoff 이후이며 관계/marker 근거가 모두 없을 때만 true
     */
    fun isLegacyUnapplied(payloadId: Long): Boolean
}

/** 처리 시도 identity는 불변이며 counts=null은 미완료 또는 과거 성과 미상이다. */
data class IndustrySourcePayloadJobLinkResult(
    val processingJobId: Long,
    val sourcePayloadId: Long,
    val priorProcessingJobId: Long?,
    val origin: String,
    val reprocessKey: UUID?,
    val parserContractVersion: String,
    val createdAt: OffsetDateTime,
    val counts: IndustrySourcePayloadSavedCounts? = null,
)

/** savedMaster는 requested 수가 아닌 실제 insert+update다. stale/deleted skip은 별도로 보존한다. */
data class IndustrySourcePayloadSavedCounts(
    val savedMasterItemCount: Int,
    val deferredRelationItemCount: Int,
    val insertedMasterCount: Int,
    val updatedMasterCount: Int,
    val skippedDeletedMasterCount: Int,
    val skippedStaleMasterCount: Int,
)
