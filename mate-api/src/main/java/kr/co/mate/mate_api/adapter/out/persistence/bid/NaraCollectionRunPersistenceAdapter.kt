package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationCompleteSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.NaraCollectionRunOperationsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.NaraCollectionRunsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/**
 * 나라장터 수집 실행 묶음 저장 port의 jOOQ 구현체다.
 */
@Repository
class NaraCollectionRunPersistenceAdapter(
    private val dsl: DSLContext,
) : NaraCollectionRunPort {
    /**
     * collectionRunKey가 없으면 새로 만들고, 이미 있으면 기존 수집 실행 묶음을 반환한다.
     */
    @Transactional
    override fun saveIfAbsent(command: NaraCollectionRunSaveCommand): NaraCollectionRunSaveResult {
        val inserted =
            dsl
                .insertInto(NARA_COLLECTION_RUNS)
                .set(NARA_COLLECTION_RUNS.COLLECTION_RUN_KEY, command.collectionRunKey)
                .set(NARA_COLLECTION_RUNS.COLLECTION_MODE, command.collectionMode.name)
                .set(NARA_COLLECTION_RUNS.WINDOW_START, command.windowStart)
                .set(NARA_COLLECTION_RUNS.WINDOW_END, command.windowEnd)
                .set(NARA_COLLECTION_RUNS.STATUS, NaraCollectionRunStatus.RUNNING.name)
                .set(NARA_COLLECTION_RUNS.STARTED_AT, command.startedAt)
                .set(NARA_COLLECTION_RUNS.CREATED_AT, command.startedAt)
                .set(NARA_COLLECTION_RUNS.UPDATED_AT, command.startedAt)
                .onConflict(NARA_COLLECTION_RUNS.COLLECTION_RUN_KEY)
                .doNothing()
                .returning()
                .fetchOne()

        val run =
            inserted
                ?: findRunByKey(command.collectionRunKey)
                ?: persistenceError("수집 실행 묶음 저장 후 다시 조회할 수 없습니다. collectionRunKey=${command.collectionRunKey}")
        val duplicate = inserted == null

        if (!duplicate) {
            insertOperations(run.idOrThrow(), command)
        }

        return run.toResult(duplicate = duplicate)
    }

    /**
     * 수집 작업 완료를 기록하고, 면허제한 작업이면 공고별 보강 상태를 확정한다.
     */
    @Transactional
    override fun completeOperation(command: NaraCollectionRunOperationCompleteSaveCommand): NaraCollectionRunOperationCompleteSaveResult {
        val run = findRunForUpdate(command.collectionRunId)
        val operation = findOperationForUpdate(command.collectionRunId, command.operation)
        val duplicate = operation.isTerminal()

        if (!duplicate) {
            when (command.operation) {
                NaraCollectionRunOperation.BID_NOTICE_LIST -> completeBidNoticeList(operation, command.completedAt)
                NaraCollectionRunOperation.LICENSE_LIMIT -> completeLicenseLimit(operation, command.completedAt)
                else -> invalidInput("아직 완료 처리를 지원하지 않는 수집 작업입니다. operation=${command.operation}")
            }
            refreshRunStatus(run.idOrThrow(), command.completedAt)
        }

        return completeResult(
            collectionRunId = run.idOrThrow(),
            operation = command.operation,
            duplicate = duplicate,
        )
    }

    private fun insertOperations(
        collectionRunId: Long,
        command: NaraCollectionRunSaveCommand,
    ) {
        command.operations.forEach { operation ->
            dsl
                .insertInto(NARA_COLLECTION_RUN_OPERATIONS)
                .set(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID, collectionRunId)
                .set(NARA_COLLECTION_RUN_OPERATIONS.OPERATION, operation.name)
                .set(NARA_COLLECTION_RUN_OPERATIONS.STATUS, NaraCollectionRunOperationStatus.PENDING.name)
                .set(NARA_COLLECTION_RUN_OPERATIONS.CREATED_AT, command.startedAt)
                .set(NARA_COLLECTION_RUN_OPERATIONS.UPDATED_AT, command.startedAt)
                .onConflict(
                    NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID,
                    NARA_COLLECTION_RUN_OPERATIONS.OPERATION,
                ).doNothing()
                .execute()
        }
    }

    private fun completeBidNoticeList(
        operation: NaraCollectionRunOperationsRecord,
        completedAt: OffsetDateTime,
    ) {
        val collectionRunId = operation.collectionRunIdOrThrow()
        val noticeCount = countRunNotices(collectionRunId)
        if (noticeCount == 0) {
            invalidInput("공고 목록 완료 처리를 하려면 이번 수집 실행에서 발견한 공고가 하나 이상 필요합니다.")
        }

        updateOperation(
            operation = operation,
            status = NaraCollectionRunOperationStatus.COMPLETED,
            totalCount = noticeCount,
            fetchedCount = noticeCount,
            sourcePayloadCount = countBidNoticeListPayloads(collectionRunId),
            completedAt = completedAt,
            errorMessage = null,
        )
    }

    private fun completeLicenseLimit(
        operation: NaraCollectionRunOperationsRecord,
        completedAt: OffsetDateTime,
    ) {
        val collectionRunId = operation.collectionRunIdOrThrow()
        ensureBidNoticeListCompleted(collectionRunId)

        val noticeIds = findRunNoticeIds(collectionRunId).toSet()
        if (noticeIds.isEmpty()) {
            invalidInput("면허제한 완료 처리를 하려면 이번 수집 실행에서 발견한 공고가 하나 이상 필요합니다.")
        }

        val hasRowsNoticeIds = findLicenseLimitHasRowsNoticeIds(collectionRunId)
        val fetchFailedNoticeIds = findLicenseLimitFetchFailedNoticeIds(collectionRunId) - hasRowsNoticeIds
        val noRowsNoticeIds = noticeIds - hasRowsNoticeIds - fetchFailedNoticeIds
        val failedCount = sumLicenseLimitFailedItemCount(collectionRunId)

        upsertEnrichmentStatuses(
            collectionRunId = collectionRunId,
            status = BidNoticeEnrichmentStatus.HAS_ROWS,
            bidNoticeIds = hasRowsNoticeIds.toList(),
            processedAt = completedAt,
        )
        upsertEnrichmentStatuses(
            collectionRunId = collectionRunId,
            status = BidNoticeEnrichmentStatus.FETCH_FAILED,
            bidNoticeIds = fetchFailedNoticeIds.toList(),
            processedAt = completedAt,
        )
        upsertEnrichmentStatuses(
            collectionRunId = collectionRunId,
            status = BidNoticeEnrichmentStatus.NO_ROWS,
            bidNoticeIds = noRowsNoticeIds.toList(),
            processedAt = completedAt,
        )

        updateOperation(
            operation = operation,
            status =
                if (failedCount > 0) {
                    NaraCollectionRunOperationStatus.PARTIALLY_FAILED
                } else {
                    NaraCollectionRunOperationStatus.COMPLETED
                },
            totalCount = noticeIds.size,
            fetchedCount = hasRowsNoticeIds.size,
            sourcePayloadCount = countLicenseLimitPayloads(collectionRunId),
            completedAt = completedAt,
            errorMessage =
                if (failedCount > 0) {
                    "면허제한 원문 JSON 처리 실패 item이 있습니다. failedCount=$failedCount"
                } else {
                    null
                },
        )
    }

    private fun updateOperation(
        operation: NaraCollectionRunOperationsRecord,
        status: NaraCollectionRunOperationStatus,
        totalCount: Int,
        fetchedCount: Int,
        sourcePayloadCount: Int,
        completedAt: OffsetDateTime,
        errorMessage: String?,
    ) {
        dsl
            .update(NARA_COLLECTION_RUN_OPERATIONS)
            .set(NARA_COLLECTION_RUN_OPERATIONS.STATUS, status.name)
            .set(NARA_COLLECTION_RUN_OPERATIONS.TOTAL_COUNT, totalCount)
            .set(NARA_COLLECTION_RUN_OPERATIONS.FETCHED_COUNT, fetchedCount)
            .set(NARA_COLLECTION_RUN_OPERATIONS.SOURCE_PAYLOAD_COUNT, sourcePayloadCount)
            .set(NARA_COLLECTION_RUN_OPERATIONS.STARTED_AT, operation.startedAt ?: completedAt)
            .set(NARA_COLLECTION_RUN_OPERATIONS.COMPLETED_AT, completedAt)
            .set(NARA_COLLECTION_RUN_OPERATIONS.ERROR_MESSAGE, errorMessage)
            .set(NARA_COLLECTION_RUN_OPERATIONS.UPDATED_AT, completedAt)
            .where(NARA_COLLECTION_RUN_OPERATIONS.ID.eq(operation.idOrThrow()))
            .execute()
    }

    private fun refreshRunStatus(
        collectionRunId: Long,
        updatedAt: OffsetDateTime,
    ) {
        val operationStatuses =
            dsl
                .select(NARA_COLLECTION_RUN_OPERATIONS.STATUS)
                .from(NARA_COLLECTION_RUN_OPERATIONS)
                .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
                .fetch { parseOperationStatus(it[NARA_COLLECTION_RUN_OPERATIONS.STATUS]) }
        val runStatus =
            when {
                operationStatuses.all { it == NaraCollectionRunOperationStatus.COMPLETED } -> NaraCollectionRunStatus.COMPLETED
                operationStatuses.any { it.isFailedTerminal() } &&
                    operationStatuses.all { it.isTerminal() } -> NaraCollectionRunStatus.PARTIALLY_FAILED
                else -> NaraCollectionRunStatus.RUNNING
            }

        dsl
            .update(NARA_COLLECTION_RUNS)
            .set(NARA_COLLECTION_RUNS.STATUS, runStatus.name)
            .set(
                NARA_COLLECTION_RUNS.COMPLETED_AT,
                if (runStatus == NaraCollectionRunStatus.RUNNING) null as OffsetDateTime? else updatedAt,
            ).set(NARA_COLLECTION_RUNS.UPDATED_AT, updatedAt)
            .where(NARA_COLLECTION_RUNS.ID.eq(collectionRunId))
            .execute()
    }

    private fun completeResult(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
        duplicate: Boolean,
    ): NaraCollectionRunOperationCompleteSaveResult {
        val run = findRunById(collectionRunId) ?: persistenceError("수집 실행 묶음을 다시 조회할 수 없습니다. id=$collectionRunId")
        val operationRow = findOperation(collectionRunId, operation) ?: persistenceError("수집 작업을 다시 조회할 수 없습니다. operation=$operation")
        val totalNoticeCount = countRunNotices(collectionRunId)
        val hasRowsCount =
            if (operation == NaraCollectionRunOperation.LICENSE_LIMIT) {
                countEnrichmentStatuses(collectionRunId, BidNoticeEnrichmentStatus.HAS_ROWS)
            } else {
                0
            }
        val noRowsCount =
            if (operation == NaraCollectionRunOperation.LICENSE_LIMIT) {
                countEnrichmentStatuses(collectionRunId, BidNoticeEnrichmentStatus.NO_ROWS)
            } else {
                0
            }

        return NaraCollectionRunOperationCompleteSaveResult(
            collectionRunId = collectionRunId,
            runStatus = parseRunStatus(run.status),
            operation = operation,
            operationStatus = parseOperationStatus(operationRow.status),
            totalNoticeCount = totalNoticeCount,
            hasRowsCount = hasRowsCount,
            noRowsCount = noRowsCount,
            failedCount =
                if (operation == NaraCollectionRunOperation.LICENSE_LIMIT) {
                    sumLicenseLimitFailedItemCount(collectionRunId)
                } else {
                    0
                },
            duplicate = duplicate,
        )
    }

    private fun ensureBidNoticeListCompleted(collectionRunId: Long) {
        val operation =
            findOperation(collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST)
                ?: invalidInput("면허제한 완료 전에 공고 목록 작업이 등록되어 있어야 합니다.")
        if (parseOperationStatus(operation.status) != NaraCollectionRunOperationStatus.COMPLETED) {
            invalidInput("면허제한 완료 전에 공고 목록 작업이 먼저 완료되어야 합니다.")
        }
    }

    private fun findRunForUpdate(collectionRunId: Long): NaraCollectionRunsRecord =
        dsl
            .selectFrom(NARA_COLLECTION_RUNS)
            .where(NARA_COLLECTION_RUNS.ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?: invalidInput("수집 실행 묶음을 찾을 수 없습니다. id=$collectionRunId")

    private fun findOperationForUpdate(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): NaraCollectionRunOperationsRecord =
        dsl
            .selectFrom(NARA_COLLECTION_RUN_OPERATIONS)
            .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(operation.name))
            .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?: invalidInput("수집 실행 묶음에 작업이 등록되어 있지 않습니다. operation=$operation")

    private fun findRunByKey(collectionRunKey: String): NaraCollectionRunsRecord? =
        dsl
            .selectFrom(NARA_COLLECTION_RUNS)
            .where(NARA_COLLECTION_RUNS.COLLECTION_RUN_KEY.eq(collectionRunKey))
            .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
            .fetchOne()

    private fun findRunById(collectionRunId: Long): NaraCollectionRunsRecord? =
        dsl
            .selectFrom(NARA_COLLECTION_RUNS)
            .where(NARA_COLLECTION_RUNS.ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
            .fetchOne()

    private fun findOperation(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): NaraCollectionRunOperationsRecord? =
        dsl
            .selectFrom(NARA_COLLECTION_RUN_OPERATIONS)
            .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(operation.name))
            .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
            .fetchOne()

    private fun countRunNotices(collectionRunId: Long): Int =
        dsl
            .selectCount()
            .from(NARA_COLLECTION_RUN_NOTICES)
            .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .fetchOne(0, Int::class.java)
            ?: 0

    private fun findRunNoticeIds(collectionRunId: Long): List<Long> =
        dsl
            .select(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .from(NARA_COLLECTION_RUN_NOTICES)
            .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .fetch(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .filterNotNull()

    private fun findLicenseLimitHasRowsNoticeIds(collectionRunId: Long): Set<Long> =
        dsl
            .selectDistinct(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .from(NARA_COLLECTION_RUN_NOTICES)
            .join(BID_NOTICE_LICENSE_LIMIT_GROUPS)
            .on(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.eq(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID))
            .join(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
            .on(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID))
            .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(NaraCollectionRunOperation.LICENSE_LIMIT.name))
            .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetch(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .filterNotNull()
            .toSet()

    private fun findLicenseLimitFetchFailedNoticeIds(collectionRunId: Long): Set<Long> =
        dsl
            .selectDistinct(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .from(NARA_COLLECTION_RUN_NOTICES)
            .join(BID_NOTICE_LICENSE_LIMIT_FAILURES)
            .on(
                BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_NO
                    .eq(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_NO)
                    .and(
                        BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_ORD
                            .eq(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_ORD),
                    ),
            ).join(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
            .on(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_PAYLOAD_ID))
            .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_FAILURES.RESOLUTION_STATUS.eq(RESOLUTION_OPEN))
            .and(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_NO.isNotNull)
            .and(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_ORD.isNotNull)
            .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(NaraCollectionRunOperation.LICENSE_LIMIT.name))
            .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetch(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .filterNotNull()
            .toSet()

    private fun countBidNoticeListPayloads(collectionRunId: Long): Int =
        dsl
            .selectCount()
            .from(BID_NOTICE_SOURCE_PAYLOADS)
            .where(BID_NOTICE_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(NaraCollectionRunOperation.BID_NOTICE_LIST.name))
            .and(BID_NOTICE_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetchOne(0, Int::class.java)
            ?: 0

    private fun countLicenseLimitPayloads(collectionRunId: Long): Int =
        dsl
            .selectCount()
            .from(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
            .where(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(NaraCollectionRunOperation.LICENSE_LIMIT.name))
            .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetchOne(0, Int::class.java)
            ?: 0

    private fun sumLicenseLimitFailedItemCount(collectionRunId: Long): Int =
        dsl
            .select(DSL.coalesce(DSL.sum(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.FAILED_ITEM_COUNT), 0))
            .from(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
            .where(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(NaraCollectionRunOperation.LICENSE_LIMIT.name))
            .and(
                BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.STATUS
                    .`in`(
                        BidNoticeLicenseLimitSourcePayloadStatus.FAILED.name,
                        BidNoticeLicenseLimitSourcePayloadStatus.PARTIALLY_PROCESSED.name,
                    ).or(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.FAILED_ITEM_COUNT.gt(0)),
            ).and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetchOne(0, Int::class.java)
            ?: 0

    private fun upsertEnrichmentStatuses(
        collectionRunId: Long,
        status: BidNoticeEnrichmentStatus,
        bidNoticeIds: List<Long>,
        processedAt: OffsetDateTime,
    ) {
        if (bidNoticeIds.isEmpty()) return

        val queries =
            bidNoticeIds.map { bidNoticeId ->
                dsl
                    .insertInto(BID_NOTICE_ENRICHMENT_STATUSES)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID, bidNoticeId)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE, BidNoticeEnrichmentType.LICENSE_LIMIT.name)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.STATUS, status.name)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID, collectionRunId)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.PROCESSED_AT, processedAt)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.ERROR_MESSAGE, null as String?)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.CREATED_AT, processedAt)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.UPDATED_AT, processedAt)
                    .onConflict(
                        BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID,
                        BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE,
                    ).where(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull)
                    .doUpdate()
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.STATUS, status.name)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID, collectionRunId)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.PROCESSED_AT, processedAt)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.ERROR_MESSAGE, null as String?)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.UPDATED_AT, processedAt)
            }

        dsl.batch(queries).execute()
    }

    private fun countEnrichmentStatuses(
        collectionRunId: Long,
        status: BidNoticeEnrichmentStatus,
    ): Int =
        dsl
            .selectCount()
            .from(BID_NOTICE_ENRICHMENT_STATUSES)
            .where(BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE.eq(BidNoticeEnrichmentType.LICENSE_LIMIT.name))
            .and(BID_NOTICE_ENRICHMENT_STATUSES.STATUS.eq(status.name))
            .and(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull)
            .fetchOne(0, Int::class.java)
            ?: 0

    private fun NaraCollectionRunsRecord.toResult(duplicate: Boolean): NaraCollectionRunSaveResult =
        NaraCollectionRunSaveResult(
            collectionRunId = idOrThrow(),
            collectionRunKey = collectionRunKey ?: persistenceError("저장된 수집 실행 묶음 key가 없습니다."),
            status = parseRunStatus(status),
            operations = findOperations(idOrThrow()),
            duplicate = duplicate,
        )

    private fun findOperations(collectionRunId: Long): List<NaraCollectionRunOperationSaveResult> =
        dsl
            .selectFrom(NARA_COLLECTION_RUN_OPERATIONS)
            .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
            .orderBy(NARA_COLLECTION_RUN_OPERATIONS.ID.asc())
            .fetch { row ->
                NaraCollectionRunOperationSaveResult(
                    operation = parseOperation(row.operation),
                    status = parseOperationStatus(row.status),
                )
            }

    private fun NaraCollectionRunsRecord.idOrThrow(): Long = id ?: persistenceError("저장된 수집 실행 묶음 id가 없습니다.")

    private fun NaraCollectionRunOperationsRecord.idOrThrow(): Long = id ?: persistenceError("저장된 수집 작업 id가 없습니다.")

    private fun NaraCollectionRunOperationsRecord.collectionRunIdOrThrow(): Long =
        collectionRunId ?: persistenceError("저장된 수집 작업의 수집 실행 묶음 id가 없습니다.")

    private fun NaraCollectionRunOperationsRecord.isTerminal(): Boolean = parseOperationStatus(status).isTerminal()

    private fun NaraCollectionRunOperationStatus.isTerminal(): Boolean =
        this == NaraCollectionRunOperationStatus.COMPLETED ||
            this == NaraCollectionRunOperationStatus.PARTIALLY_FAILED ||
            this == NaraCollectionRunOperationStatus.FAILED

    private fun NaraCollectionRunOperationStatus.isFailedTerminal(): Boolean =
        this == NaraCollectionRunOperationStatus.PARTIALLY_FAILED ||
            this == NaraCollectionRunOperationStatus.FAILED

    private fun parseRunStatus(value: String?): NaraCollectionRunStatus =
        try {
            NaraCollectionRunStatus.valueOf(value ?: persistenceError("저장된 수집 실행 묶음 상태가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 수집 실행 묶음 상태가 올바르지 않습니다. status=$value")
        }

    private fun parseOperation(value: String?): NaraCollectionRunOperation =
        try {
            NaraCollectionRunOperation.valueOf(value ?: persistenceError("저장된 수집 작업 이름이 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 수집 작업 이름이 올바르지 않습니다. operation=$value")
        }

    private fun parseOperationStatus(value: String?): NaraCollectionRunOperationStatus =
        try {
            NaraCollectionRunOperationStatus.valueOf(value ?: persistenceError("저장된 수집 작업 상태가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 수집 작업 상태가 올바르지 않습니다. status=$value")
        }

    private fun persistenceError(message: String): Nothing =
        throw MateException(
            GlobalErrorCode.INTERNAL_SERVER_ERROR,
            message,
        )

    private fun invalidInput(message: String): Nothing =
        throw MateException(
            GlobalErrorCode.INVALID_INPUT_VALUE,
            message,
        )

    private companion object {
        private const val RESOLUTION_OPEN = "OPEN"
    }
}
