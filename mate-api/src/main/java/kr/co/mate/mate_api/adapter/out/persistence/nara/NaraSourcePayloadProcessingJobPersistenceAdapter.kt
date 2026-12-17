package kr.co.mate.mate_api.adapter.out.persistence.nara

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobExhaustedFailureCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkRetryWaitCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobRecoveryCandidateQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobExhaustedCandidateResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobReadinessResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobStateResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.generated.jooq.tables.records.NaraSourcePayloadProcessingJobsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.UpdateSetMoreStep
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

/**
 * 나라장터 원문 처리 Job의 작업권과 상태 전이를 PostgreSQL에 저장하는 jOOQ adapter다.
 */
@Repository
class NaraSourcePayloadProcessingJobPersistenceAdapter(
    private val dsl: DSLContext,
) : NaraSourcePayloadProcessingJobPort,
    NaraSourcePayloadJobReadinessPort {
    /** 멱등 재요청 판정에 사용할 수 있도록 삭제된 Job까지 포함해 조회한다. */
    override fun findByRequestKeyIncludingDeleted(requestKey: String): NaraSourcePayloadJobInsertResult? =
        findJobByRequestKeyIncludingDeleted(requestKey)?.copy(duplicate = true)

    override fun findByRequestKeyIncludingDeletedForUpdate(requestKey: String): NaraSourcePayloadJobInsertResult? =
        dsl
            .selectFrom(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.REQUEST_KEY.eq(requestKey))
            .forUpdate()
            .fetchOne()
            ?.toInsertResult(duplicate = true)

    override fun findStateForUpdate(jobId: Long): NaraSourcePayloadJobStateResult? =
        dsl
            .selectFrom(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(jobId))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?.let { record ->
                NaraSourcePayloadJobStateResult(
                    jobId = required(record.id, "잠근 나라장터 원문 처리 Job ID가 없습니다."),
                    status = record.status.toJobStatus(),
                    collectionRunId = record.collectionRunId,
                    collectionOperation = record.collectionOperation.toCollectionOperation(),
                    itemCount = required(record.itemCount, "잠근 나라장터 원문 처리 Job item 수가 없습니다."),
                    succeededItemCount =
                        required(record.succeededItemCount, "잠근 나라장터 원문 처리 Job 성공 item 수가 없습니다."),
                    failedItemCount =
                        required(record.failedItemCount, "잠근 나라장터 원문 처리 Job 실패 item 수가 없습니다."),
                    excludedItemCount =
                        required(record.excludedItemCount, "잠근 나라장터 원문 처리 Job 제외 item 수가 없습니다."),
                    errorMessage = record.errorMessage,
                )
            }

    /** requestKey가 처음이면 RECEIVED Job을 만들고, 충돌하면 삭제된 row까지 포함해 기존 Job을 반환한다. */
    override fun insertIfAbsent(command: NaraSourcePayloadJobInsertCommand): NaraSourcePayloadJobInsertResult {
        val inserted =
            dsl
                .insertInto(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE, command.payloadType.name)
                .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.REQUEST_KEY, command.requestKey)
                .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID, command.collectionRunId)
                .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION, command.collectionOperation?.name)
                .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.BUSINESS_TYPE, command.businessType?.name)
                .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.QUERY_TYPE, command.queryType?.name)
                .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAGE_NO, command.pageNo)
                .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS, NaraSourcePayloadJobStatus.RECEIVED.name)
                .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ITEM_COUNT, command.itemCount)
                .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.CREATED_AT, command.savedAt)
                .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.UPDATED_AT, command.savedAt)
                .onConflict(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.REQUEST_KEY)
                .doNothing()
                .returning()
                .fetchOne()
                ?.toInsertResult(duplicate = false)

        return inserted
            ?: findJobByRequestKeyIncludingDeleted(command.requestKey)?.copy(duplicate = true)
            ?: persistenceError("나라장터 원문 처리 Job 저장 후 requestKey를 조회할 수 없습니다. requestKey=${command.requestKey}")
    }

    /** Job의 처리 종류를 조회한다. soft-delete된 Job은 처리 대상에서 제외한다. */
    override fun findPayloadType(jobId: Long): NaraSourcePayloadType? =
        dsl
            .select(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE)
            .from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(jobId))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .fetchOne(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE)
            ?.toPayloadType()

    /** 아직 시도 횟수가 남아 있고 현재 처리 가능한 Job만 생성 순서대로 조회한다. */
    override fun findRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> =
        dsl
            .select(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID)
            .from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE.eq(query.payloadType.name))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_ATTEMPT_COUNT.lt(query.maxProcessingAttempts))
            .and(recoveryReadyCondition(query.now, query.staleStartedBefore))
            .and(activeRangeBindingCondition(query.now))
            .orderBy(
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.CREATED_AT.asc(),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.asc(),
            ).limit(query.limit)
            .fetch(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID)
            .filterNotNull()

    /** 수집 실행과 작업 종류가 같은 활성 Job을 상태별로 집계한다. */
    override fun findReadiness(query: NaraSourcePayloadJobReadinessQuery): NaraSourcePayloadJobReadinessResult {
        val status = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS
        val totalCount = DSL.count()
        val pendingCount =
            DSL.count().filterWhere(
                status.`in`(
                    NaraSourcePayloadJobStatus.RECEIVED.name,
                    NaraSourcePayloadJobStatus.PROCESSING.name,
                    NaraSourcePayloadJobStatus.RETRY_WAIT.name,
                ),
            )
        val processedCount = DSL.count().filterWhere(status.eq(NaraSourcePayloadJobStatus.PROCESSED.name))
        val dataOnlyFailed = baseAmountDataOnlyFailedCondition(query.collectionOperation)
        val partiallyProcessedCount =
            DSL.count().filterWhere(status.eq(NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name).or(dataOnlyFailed))
        val failedCount = DSL.count().filterWhere(status.eq(NaraSourcePayloadJobStatus.FAILED.name).andNot(dataOnlyFailed))
        val terminalCount =
            DSL.count().filterWhere(
                status.`in`(
                    NaraSourcePayloadJobStatus.PROCESSED.name,
                    NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name,
                    NaraSourcePayloadJobStatus.FAILED.name,
                ),
            )
        val itemCount = DSL.coalesce(DSL.sum(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ITEM_COUNT), BigDecimal.ZERO)
        val succeededItemCount = DSL.coalesce(DSL.sum(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.SUCCEEDED_ITEM_COUNT), BigDecimal.ZERO)
        val failedItemCount = DSL.coalesce(DSL.sum(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.FAILED_ITEM_COUNT), BigDecimal.ZERO)
        val excludedItemCount = DSL.coalesce(DSL.sum(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.EXCLUDED_ITEM_COUNT), BigDecimal.ZERO)
        val invalidTerminalItemCountJobCount =
            DSL.count().filterWhere(
                status
                    .`in`(
                        NaraSourcePayloadJobStatus.PROCESSED.name,
                        NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name,
                    ).and(
                        NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ITEM_COUNT.ne(
                            NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.SUCCEEDED_ITEM_COUNT
                                .plus(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.FAILED_ITEM_COUNT)
                                .plus(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.EXCLUDED_ITEM_COUNT),
                        ),
                    ),
            )
        var condition =
            NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID
                .eq(query.collectionRunId)
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.eq(query.collectionOperation.name))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
        query.queryType?.let { condition = condition.and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.QUERY_TYPE.eq(it.name)) }
        val record =
            dsl
                .select(
                    totalCount,
                    pendingCount,
                    processedCount,
                    partiallyProcessedCount,
                    failedCount,
                    terminalCount,
                    itemCount,
                    succeededItemCount,
                    failedItemCount,
                    excludedItemCount,
                    invalidTerminalItemCountJobCount,
                ).from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .where(condition)
                .fetchOne()
                ?: persistenceError("나라장터 원문 처리 Job 상태를 집계할 수 없습니다. collectionRunId=${query.collectionRunId}")

        return NaraSourcePayloadJobReadinessResult(
            totalCount = record[totalCount].toLong(),
            pendingCount = record[pendingCount].toLong(),
            processedCount = record[processedCount].toLong(),
            partiallyProcessedCount = record[partiallyProcessedCount].toLong(),
            failedCount = record[failedCount].toLong(),
            terminalCount = record[terminalCount].toLong(),
            itemCount = record[itemCount].toLong(),
            succeededItemCount = record[succeededItemCount].toLong(),
            failedItemCount = record[failedItemCount].toLong(),
            excludedItemCount = record[excludedItemCount].toLong(),
            invalidTerminalItemCountJobCount = record[invalidTerminalItemCountJobCount].toLong(),
        )
    }

    /**
     * 기초금액 Job 중 처리 오류 없이 원문 item이 모두 데이터 이유로 실패한 FAILED Job을 고른다.
     *
     * 단건 재확인 응답은 item이 1개뿐인 경우가 많아, 금액 누락·대상 공고 없음 같은 데이터 실패도 Job 상태가 FAILED가 된다.
     * 이런 Job은 다른 대상의 처리와 무관한 공고 단위 실패이므로 완료 판정에서 부분 처리로 집계한다.
     * 오류 메시지가 남은 처리 실패(원문 해석·배치 실패, 재시도 소진)는 지금처럼 실패로 남긴다.
     */
    private fun baseAmountDataOnlyFailedCondition(operation: NaraCollectionRunOperation): Condition {
        if (operation != NaraCollectionRunOperation.BASE_AMOUNT) return DSL.falseCondition()
        val job = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
        return job.STATUS
            .eq(NaraSourcePayloadJobStatus.FAILED.name)
            .and(job.ERROR_MESSAGE.isNull)
            .and(job.FAILED_ITEM_COUNT.gt(0))
            .and(job.SUCCEEDED_ITEM_COUNT.eq(0))
            .and(job.ITEM_COUNT.eq(job.FAILED_ITEM_COUNT.plus(job.EXCLUDED_ITEM_COUNT)))
    }

    /** 최대 처리 시도를 모두 사용한 복구 후보를 생성 순서대로 제한 조회한다. */
    override fun findExhaustedRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> =
        dsl
            .select(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID)
            .from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE.eq(query.payloadType.name))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_ATTEMPT_COUNT.ge(query.maxProcessingAttempts))
            .and(recoveryReadyCondition(query.now, query.staleStartedBefore))
            .and(activeRangeBindingCondition(query.now))
            .orderBy(
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.CREATED_AT.asc(),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.asc(),
            ).limit(query.limit)
            .fetch(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID)
            .filterNotNull()

    /** 최대 처리 시도를 모두 사용한 후보 한 건을 조건 재검증 후 잠근다. */
    override fun findExhaustedRecoveryCandidateForUpdate(
        command: NaraSourcePayloadJobExhaustedFailureCommand,
    ): NaraSourcePayloadJobExhaustedCandidateResult? =
        dsl
            .selectFrom(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(command.jobId))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE.eq(command.payloadType.name))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_ATTEMPT_COUNT.ge(command.maxProcessingAttempts))
            .and(recoveryReadyCondition(command.now, command.staleStartedBefore))
            .forUpdate()
            .fetchOne()
            ?.toExhaustedCandidateResult()

    /** 잠근 최대 처리 시도 소진 Job 한 건을 FAILED로 확정한다. */
    override fun markExhaustedRecoveryCandidateFailed(command: NaraSourcePayloadJobExhaustedFailureCommand): Boolean =
        dsl
            .update(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS, NaraSourcePayloadJobStatus.FAILED.name)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_TOKEN, null as UUID?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_STARTED_AT, null as OffsetDateTime?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSED_AT, command.now)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ERROR_MESSAGE, command.errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.UPDATED_AT, command.now)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(command.jobId))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE.eq(command.payloadType.name))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_ATTEMPT_COUNT.ge(command.maxProcessingAttempts))
            .and(recoveryReadyCondition(command.now, command.staleStartedBefore))
            .execute() == 1

    /** 상태, 재시도 시각, stale 기준, 최대 시도 횟수를 한 UPDATE 조건으로 확인해 작업권을 선점한다. */
    override fun claim(command: NaraSourcePayloadJobClaimCommand): NaraSourcePayloadJobClaimResult? =
        dsl
            .update(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS, NaraSourcePayloadJobStatus.PROCESSING.name)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_TOKEN, command.processingToken)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_STARTED_AT, command.claimedAt)
            .set(
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_ATTEMPT_COUNT,
                DSL.coalesce(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_ATTEMPT_COUNT, 0).plus(1),
            ).set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.UPDATED_AT, command.claimedAt)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(command.jobId))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_ATTEMPT_COUNT.lt(command.maxProcessingAttempts))
            .and(claimableCondition(command.claimedAt, command.staleStartedBefore))
            .returning()
            .fetchOne()
            ?.toClaimResult()

    /** 현재 token을 가진 PROCESSING Job만 잠가 반환한다. */
    override fun findClaimForUpdate(
        jobId: Long,
        processingToken: UUID,
    ): NaraSourcePayloadJobClaimResult? =
        dsl
            .selectFrom(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(jobId))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_TOKEN.eq(processingToken))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.eq(NaraSourcePayloadJobStatus.PROCESSING.name))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?.toClaimResult()

    /** 현재 token을 가진 Job만 처리 건수와 terminal 상태를 저장한다. */
    override fun complete(command: NaraSourcePayloadJobCompleteCommand): Boolean {
        if (!command.status.isTerminal()) {
            persistenceError("나라장터 원문 처리 Job 완료 상태가 올바르지 않습니다. status=${command.status}")
        }

        return dsl
            .update(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS, command.status.name)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ITEM_COUNT, command.itemCount)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.SUCCEEDED_ITEM_COUNT, command.succeededItemCount)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.FAILED_ITEM_COUNT, command.failedItemCount)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.EXCLUDED_ITEM_COUNT, command.excludedItemCount)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSED_AT, command.completedAt)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ERROR_MESSAGE, command.errorMessage?.take(MAX_ERROR_MESSAGE_LENGTH))
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_TOKEN, null as UUID?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_STARTED_AT, null as OffsetDateTime?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.UPDATED_AT, command.completedAt)
            .whereProcessingOwner(command.jobId, command.processingToken)
            .execute() == 1
    }

    /** 현재 token을 가진 Job만 RETRY_WAIT로 바꾸고 작업권을 반납한다. */
    override fun markRetryWait(command: NaraSourcePayloadJobMarkRetryWaitCommand): Boolean =
        dsl
            .update(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS, NaraSourcePayloadJobStatus.RETRY_WAIT.name)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ERROR_MESSAGE, command.errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_TOKEN, null as UUID?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_STARTED_AT, null as OffsetDateTime?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.NEXT_RETRY_AT, command.nextRetryAt)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.UPDATED_AT, command.updatedAt)
            .whereProcessingOwner(command.jobId, command.processingToken)
            .execute() == 1

    /** 현재 token을 가진 Job만 FAILED로 바꾸고 작업권을 반납한다. */
    override fun markFailed(command: NaraSourcePayloadJobMarkFailedCommand): Boolean =
        dsl
            .update(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS, NaraSourcePayloadJobStatus.FAILED.name)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.SUCCEEDED_ITEM_COUNT, 0)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.EXCLUDED_ITEM_COUNT, 0)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ERROR_MESSAGE, command.errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSED_AT, command.failedAt)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_TOKEN, null as UUID?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_STARTED_AT, null as OffsetDateTime?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.UPDATED_AT, command.failedAt)
            .whereProcessingOwner(command.jobId, command.processingToken)
            .execute() == 1

    private fun claimableCondition(
        now: OffsetDateTime,
        staleStartedBefore: OffsetDateTime,
    ): Condition =
        NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS
            .eq(NaraSourcePayloadJobStatus.RECEIVED.name)
            .or(
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS
                    .eq(NaraSourcePayloadJobStatus.RETRY_WAIT.name)
                    .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.NEXT_RETRY_AT.le(now)),
            ).or(
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS
                    .eq(NaraSourcePayloadJobStatus.PROCESSING.name)
                    .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_STARTED_AT.le(staleStartedBefore)),
            )

    /**
     * 종료/만료/reset된 실제 bound job은 LIMIT 전에 제외한다. 서버 정리 지연이나 비활성 설정에도 앞쪽 poison 후보가 뒤 legacy를 가리지 않는다.
     * raw 부재나 caller context로 unbound를 만들지 않고 실제 run→attempt FK와 고정 계획의 정책 순서를 사용한다.
     */
    private fun activeRangeBindingCondition(now: OffsetDateTime): Condition =
        DSL.condition(
            """
            NOT EXISTS (
              SELECT 1 FROM nara_range_collection_attempts a
              JOIN nara_range_collection_targets t ON t.id=a.target_id
              JOIN nara_collection_runs r ON r.id=a.collection_run_id
              WHERE a.collection_run_id={0} AND (
                t.current_attempt_id IS DISTINCT FROM a.id OR t.status<>'RUNNING' OR r.status IN ('COMPLETED','FAILED')
                OR a.current_lease_expires_at<=CAST({1} AS TIMESTAMPTZ) OR a.processing_deadline_at<=CAST({1} AS TIMESTAMPTZ)
                OR EXISTS (SELECT 1 FROM nara_range_collection_target_groups tg WHERE tg.target_id=t.id AND tg.reservation_status<>'HELD')
                OR EXISTS (
                  SELECT 1 FROM nara_range_collection_attempt_groups ag
                  JOIN nara_range_collection_policy_events e ON e.source_operation=ag.source_operation AND e.query_type=ag.query_type
                  WHERE ag.attempt_id=a.id AND e.policy_sequence>ag.claim_reset_watermark
                    AND e.event_type IN ('VERIFIED_SUCCESS','ADMIN_RESUMED')
                    AND e.window_start<a.window_end_exclusive AND e.window_end_exclusive>a.window_start
                )
              )
            )
            """.trimIndent(),
            NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID,
            DSL.`val`(now),
        )

    private fun recoveryReadyCondition(
        now: OffsetDateTime,
        staleStartedBefore: OffsetDateTime,
    ): Condition = claimableCondition(now, staleStartedBefore)

    private fun UpdateSetMoreStep<NaraSourcePayloadProcessingJobsRecord>.whereProcessingOwner(
        jobId: Long,
        processingToken: UUID,
    ) = where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(jobId))
        .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_TOKEN.eq(processingToken))
        .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.eq(NaraSourcePayloadJobStatus.PROCESSING.name))
        .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)

    private fun NaraSourcePayloadProcessingJobsRecord.toClaimResult(): NaraSourcePayloadJobClaimResult =
        NaraSourcePayloadJobClaimResult(
            jobId = required(id, "선점한 나라장터 원문 처리 Job id가 없습니다."),
            payloadType = payloadType.toPayloadType(),
            requestKey = required(requestKey, "선점한 나라장터 원문 처리 Job requestKey가 없습니다."),
            processingToken = required(processingToken, "선점한 나라장터 원문 처리 Job token이 없습니다."),
            status = status.toJobStatus(),
            processingAttemptCount = required(processingAttemptCount, "선점한 나라장터 원문 처리 Job 시도 횟수가 없습니다."),
            processingStartedAt = required(processingStartedAt, "선점한 나라장터 원문 처리 Job 시작 시각이 없습니다."),
            itemCount = required(itemCount, "선점한 나라장터 원문 처리 Job 원문 item 수가 없습니다."),
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation.toCollectionOperation(),
            pageNo = pageNo,
            businessType = businessType.toBusinessType(),
        )

    private fun findJobByRequestKeyIncludingDeleted(requestKey: String): NaraSourcePayloadJobInsertResult? =
        dsl
            .selectFrom(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.REQUEST_KEY.eq(requestKey))
            .fetchOne()
            ?.toInsertResult(duplicate = false)

    private fun NaraSourcePayloadProcessingJobsRecord.toInsertResult(duplicate: Boolean): NaraSourcePayloadJobInsertResult =
        NaraSourcePayloadJobInsertResult(
            jobId = required(id, "저장된 나라장터 원문 처리 Job id가 없습니다."),
            payloadType = payloadType.toPayloadType(),
            requestKey = required(requestKey, "저장된 나라장터 원문 처리 Job requestKey가 없습니다."),
            status = status.toJobStatus(),
            itemCount = required(itemCount, "저장된 나라장터 원문 처리 Job 원문 item 수가 없습니다."),
            succeededItemCount = required(succeededItemCount, "저장된 나라장터 원문 처리 Job 성공 item 수가 없습니다."),
            failedItemCount = required(failedItemCount, "저장된 나라장터 원문 처리 Job 실패 item 수가 없습니다."),
            excludedItemCount = required(excludedItemCount, "저장된 나라장터 원문 처리 Job 제외 item 수가 없습니다."),
            duplicate = duplicate,
            deletedAt = deletedAt,
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation.toCollectionOperation(),
            queryType = queryType.toQueryType(),
            pageNo = pageNo,
            businessType = businessType.toBusinessType(),
        )

    private fun NaraSourcePayloadProcessingJobsRecord.toExhaustedCandidateResult(): NaraSourcePayloadJobExhaustedCandidateResult =
        NaraSourcePayloadJobExhaustedCandidateResult(
            jobId = required(id, "최대 시도를 소진한 나라장터 원문 처리 Job id가 없습니다."),
            payloadType = payloadType.toPayloadType(),
            requestKey = required(requestKey, "최대 시도를 소진한 나라장터 원문 처리 Job requestKey가 없습니다."),
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation.toCollectionOperation(),
        )

    private fun String?.toPayloadType(): NaraSourcePayloadType =
        try {
            NaraSourcePayloadType.valueOf(required(this, "나라장터 원문 처리 Job 종류가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("나라장터 원문 처리 Job 종류가 올바르지 않습니다. payloadType=$this")
        }

    private fun String?.toJobStatus(): NaraSourcePayloadJobStatus =
        try {
            NaraSourcePayloadJobStatus.valueOf(required(this, "나라장터 원문 처리 Job 상태가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("나라장터 원문 처리 Job 상태가 올바르지 않습니다. status=$this")
        }

    private fun String?.toCollectionOperation(): NaraCollectionRunOperation? {
        val value = this ?: return null
        return try {
            NaraCollectionRunOperation.valueOf(value)
        } catch (_: IllegalArgumentException) {
            persistenceError("나라장터 원문 처리 Job collectionOperation이 올바르지 않습니다. operation=$value")
        }
    }

    private fun String?.toQueryType(): NaraBidNoticeQueryType? {
        val value = this ?: return null
        return try {
            NaraBidNoticeQueryType.valueOf(value)
        } catch (_: IllegalArgumentException) {
            persistenceError("나라장터 공고 목록 Job 조회 기준이 올바르지 않습니다. queryType=$value")
        }
    }

    private fun String?.toBusinessType(): BidType? {
        val value = this ?: return null
        return try {
            BidType.valueOf(value)
        } catch (_: IllegalArgumentException) {
            persistenceError("나라장터 원문 처리 Job 업무 유형이 올바르지 않습니다. businessType=$value")
        }
    }

    private fun NaraSourcePayloadJobStatus.isTerminal(): Boolean =
        this == NaraSourcePayloadJobStatus.PROCESSED ||
            this == NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED ||
            this == NaraSourcePayloadJobStatus.FAILED

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing =
        throw MateException(
            GlobalErrorCode.INTERNAL_SERVER_ERROR,
            message,
        )

    private companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
