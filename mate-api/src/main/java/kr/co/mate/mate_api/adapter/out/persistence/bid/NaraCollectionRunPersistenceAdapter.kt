package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunOutcomeSummary
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultCompletionRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOperationCompletionPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationReadinessContextPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationCompleteSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationFailureSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationReadinessContext
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobReadinessResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.service.NaraCollectionRunOperationSequence
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.NaraCollectionRunOperationsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.NaraCollectionRunsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/**
 * 나라장터 수집 실행 저장과 작업 완료 준비 context 조회 port의 jOOQ 구현체다.
 */
@Repository
class NaraCollectionRunPersistenceAdapter(
    private val dsl: DSLContext,
    private val runTargetPort: BidNoticeBaseAmountCollectionRunTargetPort,
    private val purchaseItemCollectionPort: BidNoticePurchaseItemCollectionPort,
    private val sourcePayloadJobReadinessPort: NaraSourcePayloadJobReadinessPort,
    private val bidNoticeResultOperationCompletionPort: BidNoticeResultOperationCompletionPort,
) : NaraCollectionRunPort,
    NaraCollectionRunOperationAcceptancePort,
    NaraCollectionRunOperationReadinessContextPort {
    override fun lockCollectionRunKey(collectionRunKey: String) {
        val normalizedCollectionRunKey = collectionRunKey.trim()
        dsl.fetch(
            "SELECT pg_advisory_xact_lock(hashtextextended(?, ?))",
            normalizedCollectionRunKey,
            COLLECTION_RUN_KEY_LOCK_SEED,
        )
    }

    /** 완료 처리와 같은 Collection Run -> operation 순서로 잠그고 현재 접수 가능 상태를 반환한다. */
    @Transactional
    override fun lockForPayloadIngestion(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): NaraCollectionRunOperationStatus {
        findRunForUpdate(collectionRunId)
        return parseOperationStatus(findOperationForUpdate(collectionRunId, operation).status)
    }

    /** 활성 수집 실행과 작업을 확인하고 삭제되지 않은 기준 공고 연결 수를 조회한다. */
    override fun findContext(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): NaraCollectionRunOperationReadinessContext? {
        val noticeCount = DSL.count(NARA_COLLECTION_RUN_NOTICES.ID)
        return dsl
            .select(NARA_COLLECTION_RUNS.ID, noticeCount)
            .from(NARA_COLLECTION_RUNS)
            .join(NARA_COLLECTION_RUN_OPERATIONS)
            .on(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(NARA_COLLECTION_RUNS.ID))
            .leftJoin(NARA_COLLECTION_RUN_NOTICES)
            .on(
                NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID
                    .eq(NARA_COLLECTION_RUNS.ID)
                    .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull),
            ).where(NARA_COLLECTION_RUNS.ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
            .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(operation.name))
            .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
            .groupBy(NARA_COLLECTION_RUNS.ID)
            .fetchOne { record ->
                NaraCollectionRunOperationReadinessContext(
                    collectionRunId = record[NARA_COLLECTION_RUNS.ID] ?: persistenceError("수집 실행 묶음 ID가 없습니다."),
                    operation = operation,
                    noticeCount = record[noticeCount].toLong(),
                )
            }
    }

    /**
     * collectionRunKey가 없으면 새로 만들고, 이미 있으면 기존 수집 실행 묶음을 반환한다.
     */
    @Transactional
    override fun saveIfAbsent(command: NaraCollectionRunSaveCommand): NaraCollectionRunSaveResult {
        val normalizedCollectionRunKey = command.collectionRunKey.trim()
        lockCollectionRunKey(normalizedCollectionRunKey)
        val inserted =
            dsl
                .insertInto(NARA_COLLECTION_RUNS)
                .set(NARA_COLLECTION_RUNS.COLLECTION_RUN_KEY, normalizedCollectionRunKey)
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
                ?: findRunByKey(normalizedCollectionRunKey)
                ?: persistenceError("수집 실행 묶음 저장 후 다시 조회할 수 없습니다. collectionRunKey=$normalizedCollectionRunKey")
        val duplicate = inserted == null

        if (!duplicate) {
            insertOperations(run.idOrThrow(), command)
        }

        return run.toResult(duplicate = duplicate)
    }

    /**
     * 수집 작업 완료를 기록하고, 공고별 보강 작업이면 HAS_ROWS/NO_ROWS/FETCH_FAILED 상태를 확정한다.
     */
    @Transactional
    override fun completeOperation(command: NaraCollectionRunOperationCompleteSaveCommand): NaraCollectionRunOperationCompleteSaveResult {
        val run = findRunForUpdate(command.collectionRunId)
        val operation = findOperationForUpdate(command.collectionRunId, command.operation)
        val duplicate = operation.isTerminal()
        var bidResultCompletion: BidNoticeResultCompletionRecord? = null

        if (!duplicate) {
            when (command.operation) {
                NaraCollectionRunOperation.BID_NOTICE_LIST -> completeBidNoticeList(operation, command.completedAt)
                NaraCollectionRunOperation.LICENSE_LIMIT -> completeLicenseLimit(operation, command.completedAt)
                NaraCollectionRunOperation.PARTICIPATION_REGION -> completeParticipationRegion(operation, command.completedAt)
                NaraCollectionRunOperation.BASE_AMOUNT -> completeBaseAmount(operation, command.completedAt)
                NaraCollectionRunOperation.PURCHASE_ITEM -> completePurchaseItem(operation, command.completedAt)
                NaraCollectionRunOperation.BID_RESULT -> {
                    bidResultCompletion =
                        bidNoticeResultOperationCompletionPort.completeAfterOperationLock(
                            collectionRunId = command.collectionRunId,
                            completedAt = command.completedAt,
                        )
                    completeBidResult(operation, bidResultCompletion, command.completedAt)
                }
                else -> invalidInput("아직 완료 처리를 지원하지 않는 수집 작업입니다. operation=${command.operation}")
            }
            refreshRunStatus(run.idOrThrow(), command.completedAt)
        } else if (command.operation == NaraCollectionRunOperation.BID_RESULT) {
            bidResultCompletion =
                bidNoticeResultOperationCompletionPort.readTerminalCompletion(
                    collectionRunId = command.collectionRunId,
                    operationStatus = parseOperationStatus(operation.status),
                    totalCount = operation.totalCount?.toLong() ?: persistenceError("BID_RESULT 저장 totalCount가 없습니다."),
                    fetchedCount = operation.fetchedCount?.toLong() ?: persistenceError("BID_RESULT 저장 fetchedCount가 없습니다."),
                    sourcePayloadCount =
                        operation.sourcePayloadCount?.toLong() ?: persistenceError("BID_RESULT 저장 sourcePayloadCount가 없습니다."),
                )
        }

        return completeResult(
            collectionRunId = run.idOrThrow(),
            operation = command.operation,
            bidResultCompletion = bidResultCompletion,
            duplicate = duplicate,
        )
    }

    /** 실패 작업과 후속 작업을 잠근 뒤 FAILED/SKIPPED/ABORTED 상태를 원자적으로 확정한다. */
    @Transactional
    override fun failOperation(command: NaraCollectionRunOperationFailureSaveCommand): NaraCollectionRunOperationFailureSaveResult {
        val run = findRunForUpdate(command.collectionRunId)
        val operations = findOperationsForUpdate(command.collectionRunId)
        val operation =
            operations.firstOrNull { parseOperation(it.operation) == command.operation }
                ?: invalidInput("수집 실행 묶음에 작업이 등록되어 있지 않습니다. operation=${command.operation}")
        val operationStatus = parseOperationStatus(operation.status)
        if (operationStatus.isTerminal()) {
            if (command.operation == NaraCollectionRunOperation.BID_RESULT) {
                bidNoticeResultOperationCompletionPort.validateTerminalReservationsReleased(command.collectionRunId)
            }
            return failureResult(
                run = run,
                operation = operation,
                skippedOperations = emptyList(),
                abortedOperations = emptyList(),
                duplicate = true,
            )
        }

        validateFailurePredecessors(command, operations)
        if (command.operation == NaraCollectionRunOperation.BID_RESULT) {
            bidNoticeResultOperationCompletionPort.releaseReservationsAfterFailure(command.collectionRunId, command.failedAt)
        }
        updateFailedOperation(operation, command)
        val terminated = terminateSuccessorOperations(command, operations)
        refreshRunStatus(run.idOrThrow(), command.failedAt)

        return failureResult(
            run = findRunById(run.idOrThrow()) ?: persistenceError("수집 실행 묶음을 다시 조회할 수 없습니다."),
            operation =
                findOperation(command.collectionRunId, command.operation)
                    ?: persistenceError("실패 처리한 수집 작업을 다시 조회할 수 없습니다."),
            skippedOperations = terminated.first,
            abortedOperations = terminated.second,
            duplicate = false,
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
        val readiness = findBidNoticeListReadiness(collectionRunId)
        validateBidNoticeListReadiness(readiness)
        val noticeCount = countRunNotices(collectionRunId)
        if (noticeCount == 0) {
            completeEmptyBidNoticeList(operation, readiness, completedAt)
            return
        }

        val failedItemCount = Math.toIntExact(readiness.failedItemCount)
        val partiallyFailed = readiness.partiallyProcessedCount > 0

        updateOperation(
            operation = operation,
            status =
                if (partiallyFailed) {
                    NaraCollectionRunOperationStatus.PARTIALLY_FAILED
                } else {
                    NaraCollectionRunOperationStatus.COMPLETED
                },
            totalCount = noticeCount,
            fetchedCount = noticeCount,
            sourcePayloadCount = Math.toIntExact(readiness.totalCount),
            completedAt = completedAt,
            errorMessage =
                if (partiallyFailed) {
                    "공고 목록 원문 JSON 부분 처리 실패가 있습니다. " +
                        "partiallyProcessedCount=${readiness.partiallyProcessedCount}, failedItemCount=$failedItemCount"
                } else {
                    null
                },
        )
    }

    /**
     * 공고가 0건인 실행은 정상 처리된 빈 원문 JSON이 있을 때만 완료한다.
     */
    private fun completeEmptyBidNoticeList(
        operation: NaraCollectionRunOperationsRecord,
        readiness: NaraSourcePayloadJobReadinessResult,
        completedAt: OffsetDateTime,
    ) {
        if (readiness.itemCount != 0L) {
            invalidInput(
                "공고 목록 원문 처리 Job에는 공고가 있지만 수집 실행의 공고 목록이 비어 있습니다. " +
                    "itemCount=${readiness.itemCount}",
            )
        }

        updateOperation(
            operation = operation,
            status = NaraCollectionRunOperationStatus.COMPLETED,
            totalCount = 0,
            fetchedCount = 0,
            sourcePayloadCount = Math.toIntExact(readiness.totalCount),
            completedAt = completedAt,
            errorMessage = null,
        )
    }

    private fun completeLicenseLimit(
        operation: NaraCollectionRunOperationsRecord,
        completedAt: OffsetDateTime,
    ) {
        val collectionRunId = operation.collectionRunIdOrThrow()
        ensureBidNoticeListAllowsEnrichment(collectionRunId, "면허제한")

        val noticeIds = findRunNoticeIds(collectionRunId).toSet()
        val readiness = findLicenseLimitReadiness(collectionRunId)
        if (noticeIds.isEmpty()) {
            validateEmptyEnrichmentJobInvariant(
                collectionRunId = collectionRunId,
                operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                readiness = readiness,
            )
            completeEmptyEnrichmentOperation(operation, Math.toIntExact(readiness.totalCount), completedAt)
            return
        }
        validateLicenseLimitReadiness(readiness)

        val hasRowsNoticeIds = findLicenseLimitHasRowsNoticeIds(collectionRunId)
        val fetchFailedNoticeIds = findLicenseLimitFetchFailedNoticeIds(collectionRunId) - hasRowsNoticeIds
        val noRowsNoticeIds = noticeIds - hasRowsNoticeIds - fetchFailedNoticeIds
        val failedCount = Math.toIntExact(readiness.failedItemCount)

        upsertEnrichmentStatuses(
            enrichmentType = BidNoticeEnrichmentType.LICENSE_LIMIT,
            collectionRunId = collectionRunId,
            status = BidNoticeEnrichmentStatus.HAS_ROWS,
            bidNoticeIds = hasRowsNoticeIds.toList(),
            processedAt = completedAt,
        )
        upsertEnrichmentStatuses(
            enrichmentType = BidNoticeEnrichmentType.LICENSE_LIMIT,
            collectionRunId = collectionRunId,
            status = BidNoticeEnrichmentStatus.FETCH_FAILED,
            bidNoticeIds = fetchFailedNoticeIds.toList(),
            processedAt = completedAt,
        )
        upsertEnrichmentStatuses(
            enrichmentType = BidNoticeEnrichmentType.LICENSE_LIMIT,
            collectionRunId = collectionRunId,
            status = BidNoticeEnrichmentStatus.NO_ROWS,
            bidNoticeIds = noRowsNoticeIds.toList(),
            processedAt = completedAt,
        )

        updateOperation(
            operation = operation,
            status =
                if (readiness.partiallyProcessedCount > 0) {
                    NaraCollectionRunOperationStatus.PARTIALLY_FAILED
                } else {
                    NaraCollectionRunOperationStatus.COMPLETED
                },
            totalCount = noticeIds.size,
            fetchedCount = hasRowsNoticeIds.size,
            sourcePayloadCount = Math.toIntExact(readiness.totalCount),
            completedAt = completedAt,
            errorMessage =
                if (readiness.partiallyProcessedCount > 0) {
                    "면허제한 원문 JSON 부분 처리 실패가 있습니다. " +
                        "partiallyProcessedCount=${readiness.partiallyProcessedCount}, failedItemCount=$failedCount"
                } else {
                    null
                },
        )
    }

    private fun completeParticipationRegion(
        operation: NaraCollectionRunOperationsRecord,
        completedAt: OffsetDateTime,
    ) {
        val collectionRunId = operation.collectionRunIdOrThrow()
        ensureBidNoticeListAllowsEnrichment(collectionRunId, "참가가능지역")
        val noticeIds = findRunNoticeIds(collectionRunId).toSet()
        val readiness = findParticipationRegionReadiness(collectionRunId)
        if (noticeIds.isEmpty()) {
            validateEmptyEnrichmentJobInvariant(
                collectionRunId = collectionRunId,
                operation = NaraCollectionRunOperation.PARTICIPATION_REGION,
                readiness = readiness,
            )
            completeEmptyParticipationRegionOperation(operation, readiness, completedAt)
            return
        }
        validateParticipationRegionReadiness(readiness)

        softDeleteStaleParticipationRegions(collectionRunId, completedAt)

        val hasRowsNoticeIds = findParticipationRegionHasRowsNoticeIds(collectionRunId)
        val identifiedFetchFailedNoticeIds = findParticipationRegionFetchFailedNoticeIds(collectionRunId) - hasRowsNoticeIds
        val hasUnidentifiedFailure = hasUnidentifiedParticipationRegionFailure(collectionRunId)
        val fetchFailedNoticeIds =
            if (hasUnidentifiedFailure) {
                noticeIds - hasRowsNoticeIds
            } else {
                identifiedFetchFailedNoticeIds
            }
        val noRowsNoticeIds = noticeIds - hasRowsNoticeIds - fetchFailedNoticeIds
        val failedCount = Math.toIntExact(readiness.failedItemCount)

        upsertEnrichmentStatuses(
            enrichmentType = BidNoticeEnrichmentType.PARTICIPATION_REGION,
            collectionRunId = collectionRunId,
            status = BidNoticeEnrichmentStatus.HAS_ROWS,
            bidNoticeIds = hasRowsNoticeIds.toList(),
            processedAt = completedAt,
        )
        upsertEnrichmentStatuses(
            enrichmentType = BidNoticeEnrichmentType.PARTICIPATION_REGION,
            collectionRunId = collectionRunId,
            status = BidNoticeEnrichmentStatus.FETCH_FAILED,
            bidNoticeIds = fetchFailedNoticeIds.toList(),
            processedAt = completedAt,
        )
        upsertEnrichmentStatuses(
            enrichmentType = BidNoticeEnrichmentType.PARTICIPATION_REGION,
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
            sourcePayloadCount = Math.toIntExact(readiness.totalCount),
            completedAt = completedAt,
            errorMessage =
                if (readiness.partiallyProcessedCount > 0) {
                    "참가가능지역 원문 JSON 부분 처리 실패가 있습니다. " +
                        "partiallyProcessedCount=${readiness.partiallyProcessedCount}, failedItemCount=$failedCount"
                } else {
                    null
                },
        )
    }

    private fun completeBaseAmount(
        operation: NaraCollectionRunOperationsRecord,
        completedAt: OffsetDateTime,
    ) {
        val targetSummary = runTargetPort.lockAndFindOutcomeSummary(operation.collectionRunIdOrThrow())
        val readiness = findBaseAmountReadiness(operation.collectionRunIdOrThrow())
        if (targetSummary != null) {
            completeAutomaticBaseAmount(operation, targetSummary, readiness, completedAt)
            return
        }
        validateBaseAmountReadiness(readiness)
        val partiallyFailed = readiness.partiallyProcessedCount > 0

        updateOperation(
            operation = operation,
            status =
                if (partiallyFailed) {
                    NaraCollectionRunOperationStatus.PARTIALLY_FAILED
                } else {
                    NaraCollectionRunOperationStatus.COMPLETED
                },
            totalCount = toIntExact(readiness.itemCount, "기초금액 원문 item 수"),
            fetchedCount = toIntExact(readiness.succeededItemCount, "기초금액 원문 성공 item 수"),
            sourcePayloadCount = toIntExact(readiness.totalCount, "기초금액 원문 처리 Job 수"),
            completedAt = completedAt,
            errorMessage =
                if (partiallyFailed) {
                    "기초금액 원문 JSON 부분 처리 실패가 있습니다. " +
                        "partiallyProcessedCount=${readiness.partiallyProcessedCount}, " +
                        "failedItemCount=${readiness.failedItemCount}"
                } else {
                    null
                },
        )
    }

    /** 모든 구매품목 Job과 target outcome을 검산한 뒤 현재 목록을 한 transaction에서 교체한다. */
    private fun completePurchaseItem(
        operation: NaraCollectionRunOperationsRecord,
        completedAt: OffsetDateTime,
    ) {
        val collectionRunId = operation.collectionRunIdOrThrow()
        val collectionMode =
            dsl
                .select(NARA_COLLECTION_RUNS.COLLECTION_MODE)
                .from(NARA_COLLECTION_RUNS)
                .where(NARA_COLLECTION_RUNS.ID.eq(collectionRunId))
                .fetchOne(NARA_COLLECTION_RUNS.COLLECTION_MODE)
                ?.let {
                    runCatching { NaraCollectionMode.valueOf(it) }
                        .getOrElse { persistenceError("지원하지 않는 수집 모드입니다. collectionMode=$it") }
                } ?: persistenceError("구매품목 Run의 수집 모드가 없습니다.")
        if (collectionMode != NaraCollectionMode.MANUAL_REPAIR) {
            ensureBidNoticeListAllowsEnrichment(collectionRunId, "구매품목")
        }
        purchaseItemCollectionPort.terminalizeDeletedTargets(collectionRunId, completedAt)
        val summary = purchaseItemCollectionPort.findSummary(collectionRunId, lock = true)
        val readiness = findPurchaseItemReadiness(collectionRunId)
        if (readiness.pendingCount > 0) invalidInput("구매품목 원문 처리가 아직 끝나지 않았습니다. pending=${readiness.pendingCount}")
        if (readiness.failedCount > 0) invalidInput("구매품목 원문 처리에 최종 실패가 있습니다. failed=${readiness.failedCount}")
        if (summary.missingTargetCount > 0) invalidInput("구매품목 결과가 도착하지 않은 target이 있습니다. missing=${summary.missingTargetCount}")
        if (readiness.terminalCount != readiness.totalCount || readiness.invalidTerminalItemCountJobCount > 0) {
            persistenceError("구매품목 Job terminal 집계가 올바르지 않습니다. readiness=$readiness")
        }
        val reconciled = purchaseItemCollectionPort.reconcile(collectionRunId, completedAt)
        val allFailed = reconciled.selectedCount > 0 && reconciled.failedRetainedCount == reconciled.selectedCount
        val partiallyFailed = reconciled.failedRetainedCount > 0 || readiness.partiallyProcessedCount > 0
        updateOperation(
            operation = operation,
            status =
                when {
                    allFailed -> NaraCollectionRunOperationStatus.FAILED
                    partiallyFailed -> NaraCollectionRunOperationStatus.PARTIALLY_FAILED
                    else -> NaraCollectionRunOperationStatus.COMPLETED
                },
            totalCount = reconciled.selectedCount,
            fetchedCount = reconciled.appliedCount,
            sourcePayloadCount = toIntExact(readiness.totalCount, "구매품목 원문 처리 Job 수"),
            completedAt = completedAt,
            errorCode = if (allFailed) "PURCHASE_ITEM_ALL_TARGETS_FAILED" else null,
            errorMessage =
                when {
                    allFailed -> "모든 구매품목 target 수집에 실패했습니다."
                    partiallyFailed ->
                        "구매품목 target 또는 item 일부 처리에 실패했습니다. " +
                            "failedTargetCount=${reconciled.failedRetainedCount}, " +
                            "failedItemCount=${readiness.failedItemCount}"
                    else -> null
                },
        )
    }

    private fun findPurchaseItemReadiness(collectionRunId: Long): NaraSourcePayloadJobReadinessResult =
        sourcePayloadJobReadinessPort.findReadiness(
            NaraSourcePayloadJobReadinessQuery(
                collectionRunId,
                NaraCollectionRunOperation.PURCHASE_ITEM,
            ),
        )

    private fun completeAutomaticBaseAmount(
        operation: NaraCollectionRunOperationsRecord,
        targetSummary: BidNoticeBaseAmountCollectionRunOutcomeSummary,
        readiness: NaraSourcePayloadJobReadinessResult,
        completedAt: OffsetDateTime,
    ) {
        validateAutomaticBaseAmountReadiness(targetSummary, readiness)
        val allExternalFailed =
            targetSummary.sourcePayloadReceivedTargetCount == 0L &&
                targetSummary.externalCallFailedTargetCount == targetSummary.selectedTargetCount
        val partiallyFailed = targetSummary.externalCallFailedTargetCount > 0 || readiness.partiallyProcessedCount > 0
        val status =
            when {
                allExternalFailed -> NaraCollectionRunOperationStatus.FAILED
                partiallyFailed -> NaraCollectionRunOperationStatus.PARTIALLY_FAILED
                else -> NaraCollectionRunOperationStatus.COMPLETED
            }
        updateOperation(
            operation = operation,
            status = status,
            totalCount = toIntExact(readiness.itemCount, "기초금액 원문 item 수"),
            fetchedCount = toIntExact(readiness.succeededItemCount, "기초금액 원문 성공 item 수"),
            sourcePayloadCount = toIntExact(readiness.totalCount, "기초금액 원문 처리 Job 수"),
            completedAt = completedAt,
            errorCode = if (allExternalFailed) BASE_AMOUNT_EXTERNAL_CALL_ALL_FAILED else null,
            errorMessage =
                when {
                    allExternalFailed -> BASE_AMOUNT_EXTERNAL_CALL_ALL_FAILED_MESSAGE
                    partiallyFailed ->
                        "기초금액 자동 재확인 부분 실패가 있습니다. " +
                            "sourcePayloadReceivedTargetCount=${targetSummary.sourcePayloadReceivedTargetCount}, " +
                            "externalCallFailedTargetCount=${targetSummary.externalCallFailedTargetCount}, " +
                            "partiallyProcessedCount=${readiness.partiallyProcessedCount}, " +
                            "failedItemCount=${readiness.failedItemCount}"
                    else -> null
                },
        )
    }

    private fun validateAutomaticBaseAmountReadiness(
        targetSummary: BidNoticeBaseAmountCollectionRunOutcomeSummary,
        readiness: NaraSourcePayloadJobReadinessResult,
    ) {
        if (
            targetSummary.selectedTargetCount <= 0 ||
            targetSummary.sourcePayloadReceivedTargetCount < 0 ||
            targetSummary.externalCallFailedTargetCount < 0 ||
            targetSummary.missingTargetCount < 0
        ) {
            persistenceError("자동 BASE_AMOUNT snapshot 대상 결과 집계가 올바르지 않습니다. targetSummary=$targetSummary")
        }
        if (targetSummary.missingTargetCount > 0) {
            invalidInput("자동 BASE_AMOUNT snapshot 결과가 아직 도착하지 않았습니다. missingCount=${targetSummary.missingTargetCount}")
        }
        if (readiness.totalCount != targetSummary.sourcePayloadReceivedTargetCount) {
            persistenceError(
                "자동 BASE_AMOUNT snapshot 원문 도착 수와 Processing Job 수가 일치하지 않습니다. " +
                    "targetSummary=$targetSummary, jobCount=${readiness.totalCount}",
            )
        }
        validateTerminalBaseAmountJobs(readiness)
    }

    private fun validateBaseAmountReadiness(readiness: NaraSourcePayloadJobReadinessResult) {
        if (readiness.totalCount == 0L) {
            invalidInput("기초금액 완료 처리를 하려면 이번 수집 실행의 원문 JSON이 하나 이상 필요합니다.")
        }
        validateTerminalBaseAmountJobs(readiness)
    }

    private fun validateTerminalBaseAmountJobs(readiness: NaraSourcePayloadJobReadinessResult) {
        if (readiness.pendingCount > 0) {
            invalidInput(
                "기초금액 원문 JSON 처리가 아직 끝나지 않았습니다. " +
                    "pendingCount=${readiness.pendingCount}, totalCount=${readiness.totalCount}",
            )
        }
        if (readiness.failedCount > 0) {
            invalidInput(
                "기초금액 원문 JSON 처리에 최종 실패가 있습니다. " +
                    "failedCount=${readiness.failedCount}, totalCount=${readiness.totalCount}",
            )
        }
        if (readiness.terminalCount != readiness.totalCount) {
            persistenceError("기초금액 원문 처리 Job의 완료 상태 집계가 일치하지 않습니다. readiness=$readiness")
        }
        if (readiness.invalidTerminalItemCountJobCount > 0) {
            persistenceError("기초금액 원문 처리 Job의 item 처리 건수 등식이 일치하지 않습니다. readiness=$readiness")
        }
        if (
            readiness.itemCount !=
            readiness.succeededItemCount + readiness.failedItemCount + readiness.excludedItemCount
        ) {
            persistenceError("기초금액 원문 처리 Job의 집계 item 처리 건수 등식이 일치하지 않습니다. readiness=$readiness")
        }
        toIntExact(readiness.itemCount, "기초금액 원문 item 수")
        toIntExact(readiness.succeededItemCount, "기초금액 원문 성공 item 수")
        toIntExact(readiness.failedItemCount, "기초금액 원문 실패 item 수")
        toIntExact(readiness.excludedItemCount, "기초금액 원문 제외 item 수")
        toIntExact(readiness.totalCount, "기초금액 원문 처리 Job 수")
    }

    private fun findBaseAmountReadiness(collectionRunId: Long): NaraSourcePayloadJobReadinessResult =
        sourcePayloadJobReadinessPort.findReadiness(
            NaraSourcePayloadJobReadinessQuery(
                collectionRunId = collectionRunId,
                collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            ),
        )

    /**
     * 공고가 0건이면 참가가능지역 원문 처리 Job 상태와 관계없이 처리 건수 0으로 완료한다.
     */
    private fun completeEmptyParticipationRegionOperation(
        operation: NaraCollectionRunOperationsRecord,
        readiness: NaraSourcePayloadJobReadinessResult,
        completedAt: OffsetDateTime,
    ) {
        updateOperation(
            operation = operation,
            status = NaraCollectionRunOperationStatus.COMPLETED,
            totalCount = 0,
            fetchedCount = 0,
            sourcePayloadCount = Math.toIntExact(readiness.totalCount),
            completedAt = completedAt,
            errorMessage = null,
        )
    }

    /** 원문 요청이 없거나 아직 처리 중이거나 최종 실패한 공고 목록 Job이 있으면 완료 요청을 거부한다. */
    private fun validateBidNoticeListReadiness(readiness: NaraSourcePayloadJobReadinessResult) {
        if (readiness.totalCount == 0L) {
            invalidInput("공고 목록 완료 처리를 하려면 이번 수집 실행의 원문 JSON이 하나 이상 필요합니다.")
        }
        if (readiness.pendingCount > 0) {
            invalidInput(
                "공고 목록 원문 JSON 처리가 아직 끝나지 않았습니다. " +
                    "pendingCount=${readiness.pendingCount}, totalCount=${readiness.totalCount}",
            )
        }
        if (readiness.failedCount > 0) {
            invalidInput(
                "공고 목록 원문 JSON 처리에 최종 실패가 있습니다. " +
                    "failedCount=${readiness.failedCount}, totalCount=${readiness.totalCount}",
            )
        }
        if (readiness.terminalCount != readiness.totalCount) {
            persistenceError(
                "공고 목록 원문 처리 Job의 완료 상태 집계가 일치하지 않습니다. " +
                    "terminalCount=${readiness.terminalCount}, totalCount=${readiness.totalCount}",
            )
        }
    }

    private fun findBidNoticeListReadiness(collectionRunId: Long): NaraSourcePayloadJobReadinessResult =
        sourcePayloadJobReadinessPort.findReadiness(
            NaraSourcePayloadJobReadinessQuery(
                collectionRunId = collectionRunId,
                collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            ),
        )

    /** 원문 요청이 없거나 아직 처리 중이거나 최종 실패한 Job이 있으면 완료 요청을 거부한다. */
    private fun validateParticipationRegionReadiness(readiness: NaraSourcePayloadJobReadinessResult) {
        if (readiness.totalCount == 0L) {
            invalidInput("참가가능지역 완료 처리를 하려면 이번 수집 실행의 원문 JSON이 하나 이상 필요합니다.")
        }
        if (readiness.pendingCount > 0) {
            invalidInput(
                "참가가능지역 원문 JSON 처리가 아직 끝나지 않았습니다. " +
                    "pendingCount=${readiness.pendingCount}, totalCount=${readiness.totalCount}",
            )
        }
        if (readiness.failedCount > 0) {
            invalidInput(
                "참가가능지역 원문 JSON 처리에 최종 실패가 있습니다. " +
                    "failedCount=${readiness.failedCount}, totalCount=${readiness.totalCount}",
            )
        }
    }

    private fun findParticipationRegionReadiness(collectionRunId: Long): NaraSourcePayloadJobReadinessResult =
        sourcePayloadJobReadinessPort.findReadiness(
            NaraSourcePayloadJobReadinessQuery(
                collectionRunId = collectionRunId,
                collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
            ),
        )

    private fun validateLicenseLimitReadiness(readiness: NaraSourcePayloadJobReadinessResult) {
        if (readiness.totalCount == 0L) {
            invalidInput("면허제한 완료 처리를 하려면 이번 수집 실행의 원문 JSON이 하나 이상 필요합니다.")
        }
        if (readiness.pendingCount > 0) {
            invalidInput(
                "면허제한 원문 JSON 처리가 아직 끝나지 않았습니다. " +
                    "pendingCount=${readiness.pendingCount}, totalCount=${readiness.totalCount}",
            )
        }
        if (readiness.failedCount > 0) {
            invalidInput(
                "면허제한 원문 JSON 처리에 최종 실패가 있습니다. " +
                    "failedCount=${readiness.failedCount}, totalCount=${readiness.totalCount}",
            )
        }
        if (readiness.terminalCount != readiness.totalCount) {
            persistenceError(
                "면허제한 원문 처리 Job의 완료 상태 집계가 일치하지 않습니다. " +
                    "terminalCount=${readiness.terminalCount}, totalCount=${readiness.totalCount}",
            )
        }
    }

    private fun findLicenseLimitReadiness(collectionRunId: Long): NaraSourcePayloadJobReadinessResult =
        sourcePayloadJobReadinessPort.findReadiness(
            NaraSourcePayloadJobReadinessQuery(
                collectionRunId = collectionRunId,
                collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
            ),
        )

    /** 최초 완료 시 기준 공고가 없는 보강 작업에 활성 Job이 존재하는 모순을 거부한다. */
    private fun validateEmptyEnrichmentJobInvariant(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
        readiness: NaraSourcePayloadJobReadinessResult,
    ) {
        if (readiness.totalCount > 0L) {
            persistenceError(
                "기준 공고가 없는 수집 실행에 보강 작업 원문 처리 Job이 존재합니다. " +
                    "collectionRunId=$collectionRunId, operation=$operation, jobCount=${readiness.totalCount}",
            )
        }
    }

    /**
     * 이번 수집 실행의 공고가 0건이면 보강할 대상도 없으므로 원문 JSON 상태와 관계없이 정상 완료한다.
     */
    private fun completeEmptyEnrichmentOperation(
        operation: NaraCollectionRunOperationsRecord,
        sourcePayloadCount: Int,
        completedAt: OffsetDateTime,
    ) {
        updateOperation(
            operation = operation,
            status = NaraCollectionRunOperationStatus.COMPLETED,
            totalCount = 0,
            fetchedCount = 0,
            sourcePayloadCount = sourcePayloadCount,
            completedAt = completedAt,
            errorMessage = null,
        )
    }

    private fun completeBidResult(
        operation: NaraCollectionRunOperationsRecord,
        completion: BidNoticeResultCompletionRecord,
        completedAt: OffsetDateTime,
    ) {
        val errorMessage =
            when (completion.operationStatus) {
                NaraCollectionRunOperationStatus.PARTIALLY_FAILED ->
                    "개찰·낙찰 결과 일부 처리에 실패했습니다. failedEvidenceCount=${completion.snapshot.failureEvidenceCount}, " +
                        "failedItemCount=${completion.failedItemCount}"
                NaraCollectionRunOperationStatus.FAILED ->
                    "개찰·낙찰 결과 정상 업무 증거 없이 전체 workload가 실패했습니다. " +
                        "failedEvidenceCount=${completion.snapshot.failureEvidenceCount}, failedItemCount=${completion.failedItemCount}"
                NaraCollectionRunOperationStatus.COMPLETED -> null
                else -> persistenceError("BID_RESULT 완료 상태가 terminal 성공/실패 상태가 아닙니다. status=${completion.operationStatus}")
            }
        updateOperation(
            operation = operation,
            status = completion.operationStatus,
            totalCount = toIntExact(completion.totalCount, "BID_RESULT 전체 workload 수"),
            fetchedCount = toIntExact(completion.fetchedCount, "BID_RESULT 종결 workload 수"),
            sourcePayloadCount = toIntExact(completion.sourcePayloadCount, "BID_RESULT 원문 수"),
            completedAt = completedAt,
            errorCode = if (completion.operationStatus == NaraCollectionRunOperationStatus.FAILED) BID_RESULT_FAILURE_CODE else null,
            errorMessage = errorMessage,
        )
    }

    private fun updateOperation(
        operation: NaraCollectionRunOperationsRecord,
        status: NaraCollectionRunOperationStatus,
        totalCount: Int,
        fetchedCount: Int,
        sourcePayloadCount: Int,
        completedAt: OffsetDateTime,
        errorCode: String? = null,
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
            .set(NARA_COLLECTION_RUN_OPERATIONS.ERROR_CODE, errorCode)
            .set(NARA_COLLECTION_RUN_OPERATIONS.ERROR_MESSAGE, errorMessage)
            .set(NARA_COLLECTION_RUN_OPERATIONS.UPDATED_AT, completedAt)
            .where(NARA_COLLECTION_RUN_OPERATIONS.ID.eq(operation.idOrThrow()))
            .execute()
    }

    private fun validateFailurePredecessors(
        command: NaraCollectionRunOperationFailureSaveCommand,
        operations: List<NaraCollectionRunOperationsRecord>,
    ) {
        val nonTerminalPredecessors =
            operations
                .filter { parseOperation(it.operation) in NaraCollectionRunOperationSequence.predecessorsOf(command.operation) }
                .filterNot { parseOperationStatus(it.status).isTerminal() }
                .map { parseOperation(it.operation) }
        if (nonTerminalPredecessors.isNotEmpty()) {
            invalidInput("선행 수집 작업이 끝나기 전에 실패를 확정할 수 없습니다. operations=$nonTerminalPredecessors")
        }
    }

    private fun updateFailedOperation(
        operation: NaraCollectionRunOperationsRecord,
        command: NaraCollectionRunOperationFailureSaveCommand,
    ) {
        dsl
            .update(NARA_COLLECTION_RUN_OPERATIONS)
            .set(NARA_COLLECTION_RUN_OPERATIONS.STATUS, NaraCollectionRunOperationStatus.FAILED.name)
            .set(NARA_COLLECTION_RUN_OPERATIONS.STARTED_AT, operation.startedAt ?: command.failedAt)
            .set(NARA_COLLECTION_RUN_OPERATIONS.COMPLETED_AT, command.failedAt)
            .set(NARA_COLLECTION_RUN_OPERATIONS.ERROR_CODE, command.errorCode)
            .set(NARA_COLLECTION_RUN_OPERATIONS.ERROR_MESSAGE, command.errorMessage)
            .set(NARA_COLLECTION_RUN_OPERATIONS.UPDATED_AT, command.failedAt)
            .where(NARA_COLLECTION_RUN_OPERATIONS.ID.eq(operation.idOrThrow()))
            .execute()
    }

    private fun terminateSuccessorOperations(
        command: NaraCollectionRunOperationFailureSaveCommand,
        operations: List<NaraCollectionRunOperationsRecord>,
    ): Pair<List<NaraCollectionRunOperation>, List<NaraCollectionRunOperation>> {
        val skipped = mutableListOf<NaraCollectionRunOperation>()
        val aborted = mutableListOf<NaraCollectionRunOperation>()

        operations
            .filter { parseOperation(it.operation) in NaraCollectionRunOperationSequence.successorsOf(command.operation) }
            .filterNot { parseOperationStatus(it.status).isTerminal() }
            .forEach { row ->
                val operation = parseOperation(row.operation)
                val targetStatus =
                    when (parseOperationStatus(row.status)) {
                        NaraCollectionRunOperationStatus.RUNNING -> NaraCollectionRunOperationStatus.ABORTED
                        NaraCollectionRunOperationStatus.PENDING ->
                            if (countActiveJobs(command.collectionRunId, operation) == 0) {
                                NaraCollectionRunOperationStatus.SKIPPED
                            } else {
                                NaraCollectionRunOperationStatus.ABORTED
                            }
                        else -> persistenceError("후속 수집 작업 종료 대상 상태가 올바르지 않습니다. operation=$operation")
                    }
                updateNeutralTerminalOperation(row, targetStatus, command.failedAt)
                if (targetStatus == NaraCollectionRunOperationStatus.SKIPPED) skipped += operation else aborted += operation
            }

        return skipped to aborted
    }

    private fun updateNeutralTerminalOperation(
        operation: NaraCollectionRunOperationsRecord,
        status: NaraCollectionRunOperationStatus,
        completedAt: OffsetDateTime,
    ) {
        dsl
            .update(NARA_COLLECTION_RUN_OPERATIONS)
            .set(NARA_COLLECTION_RUN_OPERATIONS.STATUS, status.name)
            .set(NARA_COLLECTION_RUN_OPERATIONS.COMPLETED_AT, completedAt)
            .set(NARA_COLLECTION_RUN_OPERATIONS.ERROR_CODE, null as String?)
            .set(NARA_COLLECTION_RUN_OPERATIONS.ERROR_MESSAGE, null as String?)
            .set(NARA_COLLECTION_RUN_OPERATIONS.UPDATED_AT, completedAt)
            .where(NARA_COLLECTION_RUN_OPERATIONS.ID.eq(operation.idOrThrow()))
            .execute()
    }

    private fun countActiveJobs(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): Int =
        dsl
            .selectCount()
            .from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.eq(operation.name))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .fetchOne(0, Int::class.java)
            ?: 0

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
        val runStatus = resolveRunStatus(operationStatuses)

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

    private fun resolveRunStatus(operationStatuses: List<NaraCollectionRunOperationStatus>): NaraCollectionRunStatus {
        if (operationStatuses.isEmpty()) persistenceError("수집 실행 묶음에 등록된 작업이 없습니다.")
        if (operationStatuses.any { !it.isTerminal() }) return NaraCollectionRunStatus.RUNNING
        if (operationStatuses.all { it == NaraCollectionRunOperationStatus.COMPLETED }) {
            return NaraCollectionRunStatus.COMPLETED
        }
        if (operationStatuses.any { it == NaraCollectionRunOperationStatus.PARTIALLY_FAILED }) {
            return NaraCollectionRunStatus.PARTIALLY_FAILED
        }
        if (operationStatuses.any { it == NaraCollectionRunOperationStatus.FAILED }) {
            val hasSuccessfulOperation =
                operationStatuses.any {
                    it == NaraCollectionRunOperationStatus.COMPLETED ||
                        it == NaraCollectionRunOperationStatus.PARTIALLY_FAILED
                }
            return if (hasSuccessfulOperation) NaraCollectionRunStatus.PARTIALLY_FAILED else NaraCollectionRunStatus.FAILED
        }
        persistenceError("직접 실패한 작업 없이 중립 종료 상태만 존재합니다. statuses=$operationStatuses")
    }

    private fun completeResult(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
        bidResultCompletion: BidNoticeResultCompletionRecord?,
        duplicate: Boolean,
    ): NaraCollectionRunOperationCompleteSaveResult {
        val run = findRunById(collectionRunId) ?: persistenceError("수집 실행 묶음을 다시 조회할 수 없습니다. id=$collectionRunId")
        val operationRow = findOperation(collectionRunId, operation) ?: persistenceError("수집 작업을 다시 조회할 수 없습니다. operation=$operation")
        val totalNoticeCount = countRunNotices(collectionRunId)
        val hasRowsCount =
            operation.toEnrichmentType()?.let { enrichmentType ->
                countEnrichmentStatuses(collectionRunId, enrichmentType, BidNoticeEnrichmentStatus.HAS_ROWS)
            } ?: 0
        val noRowsCount =
            operation.toEnrichmentType()?.let { enrichmentType ->
                countEnrichmentStatuses(collectionRunId, enrichmentType, BidNoticeEnrichmentStatus.NO_ROWS)
            } ?: 0

        return NaraCollectionRunOperationCompleteSaveResult(
            collectionRunId = collectionRunId,
            runStatus = parseRunStatus(run.status),
            operation = operation,
            operationStatus = parseOperationStatus(operationRow.status),
            totalNoticeCount = totalNoticeCount,
            hasRowsCount = hasRowsCount,
            noRowsCount = noRowsCount,
            failedCount =
                when (operation) {
                    NaraCollectionRunOperation.BID_NOTICE_LIST ->
                        Math.toIntExact(findBidNoticeListReadiness(collectionRunId).failedItemCount)
                    NaraCollectionRunOperation.LICENSE_LIMIT ->
                        if (totalNoticeCount == 0) 0 else Math.toIntExact(findLicenseLimitReadiness(collectionRunId).failedItemCount)
                    NaraCollectionRunOperation.PARTICIPATION_REGION ->
                        if (totalNoticeCount == 0) {
                            0
                        } else {
                            Math.toIntExact(findParticipationRegionReadiness(collectionRunId).failedItemCount)
                        }
                    NaraCollectionRunOperation.BASE_AMOUNT ->
                        toIntExact(findBaseAmountReadiness(collectionRunId).failedItemCount, "기초금액 원문 실패 item 수")
                    NaraCollectionRunOperation.PURCHASE_ITEM ->
                        toIntExact(findPurchaseItemReadiness(collectionRunId).failedItemCount, "구매품목 원문 실패 item 수")
                    NaraCollectionRunOperation.BID_RESULT ->
                        toIntExact(
                            bidResultCompletion?.failedItemCount
                                ?: persistenceError("BID_RESULT 완료 결과가 없습니다."),
                            "BID_RESULT 실패 item 수",
                        )
                    else -> 0
                },
            bidResultCompletion = bidResultCompletion,
            duplicate = duplicate,
        )
    }

    private fun failureResult(
        run: NaraCollectionRunsRecord,
        operation: NaraCollectionRunOperationsRecord,
        skippedOperations: List<NaraCollectionRunOperation>,
        abortedOperations: List<NaraCollectionRunOperation>,
        duplicate: Boolean,
    ): NaraCollectionRunOperationFailureSaveResult =
        NaraCollectionRunOperationFailureSaveResult(
            collectionRunId = run.idOrThrow(),
            runStatus = parseRunStatus(run.status),
            operation = parseOperation(operation.operation),
            operationStatus = parseOperationStatus(operation.status),
            skippedOperations = skippedOperations,
            abortedOperations = abortedOperations,
            duplicate = duplicate,
        )

    private fun ensureBidNoticeListAllowsEnrichment(
        collectionRunId: Long,
        operationDescription: String,
    ) {
        val operation =
            findOperation(collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST)
                ?: invalidInput("$operationDescription 완료 전에 공고 목록 작업이 등록되어 있어야 합니다.")
        if (
            parseOperationStatus(operation.status) !in
            setOf(
                NaraCollectionRunOperationStatus.COMPLETED,
                NaraCollectionRunOperationStatus.PARTIALLY_FAILED,
            )
        ) {
            invalidInput("$operationDescription 완료 전에 공고 목록 작업이 먼저 완료되어야 합니다.")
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

    private fun findOperationsForUpdate(collectionRunId: Long): List<NaraCollectionRunOperationsRecord> =
        NaraCollectionRunOperationSequence
            .orderedRegistered(
                dsl
                    .select(NARA_COLLECTION_RUN_OPERATIONS.OPERATION)
                    .from(NARA_COLLECTION_RUN_OPERATIONS)
                    .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
                    .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
                    .fetch { parseOperation(it[NARA_COLLECTION_RUN_OPERATIONS.OPERATION]) }
                    .toSet(),
            ).map { operation -> findOperationForUpdate(collectionRunId, operation) }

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

    private fun findParticipationRegionHasRowsNoticeIds(collectionRunId: Long): Set<Long> =
        dsl
            .selectDistinct(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .from(NARA_COLLECTION_RUN_NOTICES)
            .join(BID_NOTICE_PARTICIPATION_REGIONS)
            .on(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.eq(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID))
            .join(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
            .on(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_PARTICIPATION_REGIONS.SOURCE_PAYLOAD_ID))
            .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
            .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(
                BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(
                    NaraCollectionRunOperation.PARTICIPATION_REGION.name,
                ),
            ).and(
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.`in`(
                    NaraSourcePayloadJobStatus.PROCESSED.name,
                    NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name,
                ),
            ).and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetch(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .filterNotNull()
            .toSet()

    private fun findParticipationRegionFetchFailedNoticeIds(collectionRunId: Long): Set<Long> {
        val failedByPayload =
            dsl
                .selectDistinct(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
                .from(NARA_COLLECTION_RUN_NOTICES)
                .join(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
                .on(
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_NO
                        .eq(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_NO)
                        .and(
                            BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD
                                .eq(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_ORD),
                        ),
                ).join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
                .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(
                        NaraCollectionRunOperation.PARTICIPATION_REGION.name,
                    ),
                ).and(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.eq(NaraSourcePayloadJobStatus.FAILED.name),
                ).and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .fetch(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
                .filterNotNull()
                .toSet()
        val failedByItem =
            dsl
                .selectDistinct(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
                .from(NARA_COLLECTION_RUN_NOTICES)
                .join(BID_NOTICE_PARTICIPATION_REGION_FAILURES)
                .on(
                    BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO
                        .eq(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_NO)
                        .and(
                            BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD
                                .eq(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_ORD),
                        ),
                ).join(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
                .on(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_PAYLOAD_ID))
                .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
                .and(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RESOLUTION_STATUS.eq(RESOLUTION_OPEN))
                .and(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO.isNotNull)
                .and(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD.isNotNull)
                .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(
                        NaraCollectionRunOperation.PARTICIPATION_REGION.name,
                    ),
                ).and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .fetch(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
                .filterNotNull()
                .toSet()

        return failedByPayload + failedByItem
    }

    private fun hasUnidentifiedParticipationRegionFailure(collectionRunId: Long): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
                .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(
                        NaraCollectionRunOperation.PARTICIPATION_REGION.name,
                    ),
                ).and(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.eq(
                        NaraSourcePayloadJobStatus.FAILED.name,
                    ),
                ).and(
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_NO
                        .isNull
                        .or(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD.isNull),
                ).and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull),
        ) ||
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(BID_NOTICE_PARTICIPATION_REGION_FAILURES)
                    .join(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
                    .on(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_PAYLOAD_ID))
                    .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
                    .and(
                        BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(
                            NaraCollectionRunOperation.PARTICIPATION_REGION.name,
                        ),
                    ).and(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RESOLUTION_STATUS.eq(RESOLUTION_OPEN))
                    .and(
                        BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO
                            .isNull
                            .or(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD.isNull),
                    ).and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull),
            )

    /**
     * 이번 실행에서 한 행 이상 다시 확인된 공고만 대상으로 이전 실행의 누락된 연결을 비활성화한다.
     */
    private fun softDeleteStaleParticipationRegions(
        collectionRunId: Long,
        deletedAt: OffsetDateTime,
    ) {
        if (hasUnidentifiedParticipationRegionFailure(collectionRunId)) return

        val currentPayloadIds =
            dsl
                .select(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID)
                .from(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
                .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(
                        NaraCollectionRunOperation.PARTICIPATION_REGION.name,
                    ),
                ).and(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.`in`(
                        NaraSourcePayloadJobStatus.PROCESSED.name,
                        NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name,
                    ),
                ).and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .fetch(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID)
                .filterNotNull()
        if (currentPayloadIds.isEmpty()) return

        val runNoticeIds = findRunNoticeIds(collectionRunId).toSet()
        val failedPayloadNoticeIds = findParticipationRegionBatchFailedNoticeIds(collectionRunId)
        val failureReferences = findParticipationRegionFailureReferences(collectionRunId)
        val unsafeNoticeIds = failedPayloadNoticeIds + failureReferences.filter { it.rawRegionName == null }.map { it.bidNoticeId }
        val protectedRegionNamesByNoticeId =
            failureReferences
                .mapNotNull { reference -> reference.rawRegionName?.let { reference.bidNoticeId to it } }
                .groupBy({ it.first }, { it.second })
        val refreshedNoticeIds =
            dsl
                .selectDistinct(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID)
                .from(BID_NOTICE_PARTICIPATION_REGIONS)
                .where(BID_NOTICE_PARTICIPATION_REGIONS.SOURCE_PAYLOAD_ID.`in`(currentPayloadIds))
                .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
                .fetch(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID)
                .filterNotNull()
                .filterTo(mutableSetOf()) { it in runNoticeIds && it !in unsafeNoticeIds }
        if (refreshedNoticeIds.isEmpty()) return

        val queries =
            refreshedNoticeIds.map { bidNoticeId ->
                var condition =
                    BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID
                        .eq(bidNoticeId)
                        .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
                        .and(
                            BID_NOTICE_PARTICIPATION_REGIONS.SOURCE_PAYLOAD_ID
                                .isNull
                                .or(BID_NOTICE_PARTICIPATION_REGIONS.SOURCE_PAYLOAD_ID.notIn(currentPayloadIds)),
                        )
                protectedRegionNamesByNoticeId[bidNoticeId]
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { protectedNames ->
                        condition = condition.and(BID_NOTICE_PARTICIPATION_REGIONS.RAW_REGION_NAME.notIn(protectedNames))
                    }

                dsl
                    .update(BID_NOTICE_PARTICIPATION_REGIONS)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT, deletedAt)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.UPDATED_AT, deletedAt)
                    .where(condition)
            }

        dsl.batch(queries).execute()
    }

    private fun findParticipationRegionBatchFailedNoticeIds(collectionRunId: Long): Set<Long> =
        dsl
            .selectDistinct(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .from(NARA_COLLECTION_RUN_NOTICES)
            .join(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
            .on(
                BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_NO
                    .eq(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_NO)
                    .and(
                        BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD
                            .eq(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_ORD),
                    ),
            ).join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(
                BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(
                    NaraCollectionRunOperation.PARTICIPATION_REGION.name,
                ),
            ).and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.eq(NaraSourcePayloadJobStatus.FAILED.name))
            .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetch(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .filterNotNull()
            .toSet()

    private fun findParticipationRegionFailureReferences(collectionRunId: Long): List<ParticipationRegionFailureReference> =
        dsl
            .select(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID, BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_REGION_NAME)
            .from(NARA_COLLECTION_RUN_NOTICES)
            .join(BID_NOTICE_PARTICIPATION_REGION_FAILURES)
            .on(
                BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO
                    .eq(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_NO)
                    .and(
                        BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD
                            .eq(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_ORD),
                    ),
            ).join(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
            .on(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_PAYLOAD_ID))
            .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RESOLUTION_STATUS.eq(RESOLUTION_OPEN))
            .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(
                BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(
                    NaraCollectionRunOperation.PARTICIPATION_REGION.name,
                ),
            ).and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetch { record ->
                ParticipationRegionFailureReference(
                    bidNoticeId = record[NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID] ?: persistenceError("참가가능지역 실패 공고 ID가 없습니다."),
                    rawRegionName = record[BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_REGION_NAME],
                )
            }

    private fun upsertEnrichmentStatuses(
        enrichmentType: BidNoticeEnrichmentType,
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
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE, enrichmentType.name)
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
                    .where(
                        DSL
                            .condition(status == BidNoticeEnrichmentStatus.HAS_ROWS)
                            .or(BID_NOTICE_ENRICHMENT_STATUSES.STATUS.ne(BidNoticeEnrichmentStatus.HAS_ROWS.name)),
                    )
            }

        dsl.batch(queries).execute()
    }

    private fun countEnrichmentStatuses(
        collectionRunId: Long,
        enrichmentType: BidNoticeEnrichmentType,
        status: BidNoticeEnrichmentStatus,
    ): Int =
        dsl
            .selectCount()
            .from(BID_NOTICE_ENRICHMENT_STATUSES)
            .where(BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE.eq(enrichmentType.name))
            .and(BID_NOTICE_ENRICHMENT_STATUSES.STATUS.eq(status.name))
            .and(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull)
            .fetchOne(0, Int::class.java)
            ?: 0

    private fun NaraCollectionRunOperation.toEnrichmentType(): BidNoticeEnrichmentType? =
        when (this) {
            NaraCollectionRunOperation.LICENSE_LIMIT -> BidNoticeEnrichmentType.LICENSE_LIMIT
            NaraCollectionRunOperation.PARTICIPATION_REGION -> BidNoticeEnrichmentType.PARTICIPATION_REGION
            else -> null
        }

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
            this == NaraCollectionRunOperationStatus.FAILED ||
            this == NaraCollectionRunOperationStatus.SKIPPED ||
            this == NaraCollectionRunOperationStatus.ABORTED

    private fun toIntExact(
        value: Long,
        description: String,
    ): Int {
        if (value < 0 || value > Int.MAX_VALUE) {
            persistenceError("$description 집계가 Int 범위를 벗어났습니다. value=$value")
        }
        return value.toInt()
    }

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

    private data class ParticipationRegionFailureReference(
        val bidNoticeId: Long,
        val rawRegionName: String?,
    )

    private companion object {
        private const val RESOLUTION_OPEN = "OPEN"
        private const val COLLECTION_RUN_KEY_LOCK_SEED = 0x4D4154454E415241L
        private const val BASE_AMOUNT_EXTERNAL_CALL_ALL_FAILED = "BASE_AMOUNT_EXTERNAL_CALL_ALL_FAILED"
        private const val BASE_AMOUNT_EXTERNAL_CALL_ALL_FAILED_MESSAGE =
            "기초금액 자동 재확인 대상의 나라장터 호출이 모두 실패했습니다."
        private const val BID_RESULT_FAILURE_CODE = "BID_RESULT_ALL_WORKLOAD_FAILED"
    }
}
