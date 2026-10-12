package kr.co.mate.mate_api.application.port.out.industry.sync

import java.time.OffsetDateTime

/** 불변 FULL 실행과 검산 결과를 저장한다. 공통 Job 상태와 변경 번호를 별도 저장하지 않는다. */
interface IndustryMasterSyncRunPort {
    /** V59 singleton을 잠근다. 호출자는 쓰기 TX여야 하며 run/Job/source보다 먼저 호출한다. */
    fun lockPublicationGuard()

    /**
     * 전체·부분 게시 chain의 현재 leaf를 찾는다. Clock/ID 정렬로 현재를 추측하지 않는다.
     * @return 아직 적용이 없으면 null
     * @throws kr.co.mate.mate_api.global.exception.MateException leaf가 여러 개면 I014
     */
    fun latestAppliedRunId(): Long?

    /**
     * 등록 key가 소유한 고정 회차를 읽는다.
     * @param key 실제 producer 실행 식별자
     * @return 처음 등록하는 key면 null
     */
    fun findByProducerKey(key: String): IndustryMasterSyncRunRecord?

    /**
     * 회차 identity와 저장된 검산 결과를 읽는다.
     * @param id 회차 ID
     * @param forUpdate true이면 같은 쓰기 TX에서 행을 잠근다.
     * @return 회차가 없으면 null
     */
    fun findById(
        id: Long,
        forUpdate: Boolean = false,
    ): IndustryMasterSyncRunRecord?

    /**
     * 검증된 FULL 상수와 최초 baseline으로 실행을 만든다.
     * @param key 실제 실행 식별자
     * @param rows 고정 페이지 크기 1..999
     * @param previousAppliedRunId V59 잠금 아래 읽은 현재 leaf. null은 첫 baseline이다.
     * @param at Clock의 등록 시각
     * @return 새 회차의 고정 identity
     */
    fun insert(
        key: String,
        rows: Int,
        previousAppliedRunId: Long?,
        at: OffsetDateTime,
    ): IndustryMasterSyncRunRecord

    /**
     * 첫 유효 page1의 총수를 한 번 고정한다.
     * @param id 잠근 회차
     * @param total 검증된 비음수 원천 총수
     * @param pages max(1, ceil(total/rows))
     * @param at Clock의 수신 시각
     * @throws kr.co.mate.mate_api.global.exception.MateException 이미 고정된 metadata면 I014
     */
    fun setMetadata(
        id: Long,
        total: Int,
        pages: Int,
        at: OffsetDateTime,
    )

    /**
     * 회차·current-only 페이지 집계·전체 이력 변경 번호를 한 DB snapshot에서 읽는다.
     * @param id 회차 ID
     * @return 없으면 null. revision은 모든 link의 1+4*attempt+phase 합이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 정수 범위를 넘거나 이력이 손상되면 I014
     */
    fun snapshot(id: Long): IndustryMasterSyncRunSnapshot?

    /**
     * 한 회차의 불변 원문과 current Job 선택만 읽는다.
     * @param id 회차 ID. 전체 운영 원문은 조회하지 않는다.
     * @param forUpdate true이면 선택 Job들을 먼저 잠근 TX에서 raw ID 순으로 잠근다.
     * @return page 순서 목록. 아직 원문이 없으면 empty다.
     */
    fun pages(
        id: Long,
        forUpdate: Boolean = false,
    ): List<IndustryMasterSyncPageRecord>

    /**
     * 잠근 회차의 최종 검산을 저장한다. 전체·부분 게시와 같은 revision의 v3 검산은 이후 갱신할 수 없다.
     * @param id 대상 회차
     * @param validation 입력 revision/manifest와 실제 검산·반영 수. BLOCKED 차이 수는 null이다.
     * @param at Clock의 검산/반영 시각
     * @throws kr.co.mate.mate_api.global.exception.MateException 대상이 바뀌거나 변경 행수가 맞지 않으면 I014
     */
    fun saveValidation(
        id: Long,
        validation: IndustryMasterSyncValidation,
        at: OffsetDateTime,
    )

    /**
     * 게시에 사용한 current Job을 모든 페이지에 고정한다. 회차 전체·부분 게시 저장과 같은 TX여야 한다.
     * @param id 잠근 완료 회차
     * @param pages 준비와 잠근 재조회가 일치한 페이지 선택
     * @throws kr.co.mate.mate_api.global.exception.MateException current가 달라지거나 이미 선택됐으면 I014
     */
    fun selectPublishedJobs(
        id: Long,
        pages: List<IndustryMasterSyncPageRecord>,
    )
}

/** manifest 입력과 해석할 원문이다. token·오류 자유문은 읽지 않는다. */
data class IndustryMasterSyncPageRecord(
    val id: Long,
    val pageNo: Int,
    val contentHash: String,
    val processingJobId: Long,
    val parserContractVersion: String,
    val status: String,
    val itemCount: Int,
    val payloadJson: tools.jackson.databind.JsonNode,
    val publishedProcessingJobId: Long?,
    val source: String,
    val operation: String,
    val requestKey: String,
    val requestParams: tools.jackson.databind.JsonNode,
    val fetchedAt: OffsetDateTime,
)

/** BLOCKED의 차이 수는 null이며 전체·부분 게시에는 검산/반영 수를 모두 기록한다. accepted는 채택한 고유 방향 pair 수다. */
data class IndustryMasterSyncValidation(
    val status: String,
    val revision: Long,
    val manifestDigest: String,
    val unresolved: Int,
    val deferred: Int,
    val resolvedNames: Int,
    val added: Int? = null,
    val updated: Int? = null,
    val deactivated: Int? = null,
    val accepted: Int? = null,
)

/** 저장된 회차 검산 결과. status=BLOCKED라도 revision이 달라졌는지는 snapshot과 함께 판정한다. */
data class IndustryMasterSyncRunRecord(
    val id: Long,
    val producerRunKey: String,
    val numOfRows: Int,
    val previousAppliedRunId: Long?,
    val totalCount: Int?,
    val expectedPageCount: Int?,
    val status: String,
    val validationRevision: Long?,
    val parserContractVersion: String?,
    val manifestDigest: String?,
    val finalUnresolvedItemCount: Int?,
    val finalDeferredRelationItemCount: Int?,
    val resolvedNameCount: Int?,
    val addedRelationCount: Int?,
    val updatedRelationCount: Int?,
    val deactivatedRelationCount: Int?,
    val acceptedRelationPairCount: Int? = null,
) {
    /** 전체·부분 게시 모두 회차와 선택 Job이 동결된 최종 상태다. */
    val isPublished: Boolean get() = status == "APPLIED" || status == "PARTIALLY_APPLIED"
}

/** 페이지는 현재 Job만 세며 revision만 모든 명시 시도 이력을 포함한다. */
data class IndustryMasterSyncRunSnapshot(
    val run: IndustryMasterSyncRunRecord,
    val revision: Long,
    val sourcePayloadCount: Int,
    val pendingPayloadCount: Int,
    val processedPayloadCount: Int,
    val partiallyProcessedPayloadCount: Int,
    val failedPayloadCount: Int,
)
