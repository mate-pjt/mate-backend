package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeLicenseLimitCompletionEvidenceReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeLicenseLimitPublicationStore
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeParticipationRegionCompletionEvidenceReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeParticipationRegionPublicationStore
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunOutcomeSummary
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultCompletionRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOperationCompletionPort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoverageCompletionPort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageManagedScopePort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageScopeOrigin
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
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitIndustryIndexPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryIndexSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobReadinessResult
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeLicenseLimitPublicationPlanner
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeParticipationRegionPublicationPlanner
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionPublication
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.service.NaraCollectionRunOperationSequence
import kr.co.mate.mate_api.generated.jooq.tables.records.NaraCollectionRunOperationsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.NaraCollectionRunsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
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
    private val participationRegionEvidenceReader: BidNoticeParticipationRegionCompletionEvidenceReader,
    private val participationRegionPublicationPlanner: BidNoticeParticipationRegionPublicationPlanner,
    private val participationRegionPublicationStore: BidNoticeParticipationRegionPublicationStore,
    private val licenseLimitEvidenceReader: BidNoticeLicenseLimitCompletionEvidenceReader,
    private val licenseLimitPublicationPlanner: BidNoticeLicenseLimitPublicationPlanner,
    private val licenseLimitPublicationStore: BidNoticeLicenseLimitPublicationStore,
    private val licenseLimitIndustryIndexPort: BidNoticeLicenseLimitIndustryIndexPort,
    private val coveragePort: NaraCollectionCoveragePort,
    private val coverageCompletionPort: NaraCollectionCoverageCompletionPort,
    private val coverageManagedScopePort: NaraCoverageManagedScopePort,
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
     * 같은 key의 생성 경합을 직렬화하고 실행·작업·선택적 계획을 한 transaction에서 저장하거나 재조회한다.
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
            command.coverage?.let {
                coveragePort.savePlan(run.idOrThrow(), it)
                // 실제 BACKFILL 접수와 관리 범위를 함께 저장해 이후 실행 실패로 범위가 사라지지 않게 한다.
                if (command.collectionMode == NaraCollectionMode.BACKFILL) {
                    coverageManagedScopePort.registerManagedScope(
                        NaraCoverageScopeOrigin.DIRECT_BACKFILL_RUN,
                        run.idOrThrow().toString(),
                        NaraCoverageInterval(it.windowStart, it.windowEndExclusive),
                        it.expectedGroups,
                        command.startedAt.toInstant(),
                    )
                }
            }
        } else {
            val existingPlan = coveragePort.findPlan(run.idOrThrow())
            if (command.coverage != null || existingPlan != null) {
                // 같은 key에 legacy 계획을 추가하거나 기존 opt-in 계획을 제거하는 것도 충돌이다.
                val operations = findOperationsForUpdate(run.idOrThrow()).map { parseOperation(it.operation) }.toSet()
                if (existingPlan != command.coverage ||
                    run.collectionMode != command.collectionMode.name ||
                    run.windowStart?.toInstant() != command.windowStart.toInstant() ||
                    run.windowEnd?.toInstant() != command.windowEnd.toInstant() ||
                    operations != command.operations.toSet()
                ) {
                    throw MateException(NaraCollectionCoverageErrorCode.CONTRACT_CONFLICT)
                }
            }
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
                NaraCollectionRunOperation.BID_NOTICE_LIST -> {
                    coverageCompletionPort.completeAfterOperationLock(command.collectionRunId, command.completedAt)
                    completeBidNoticeList(operation, command.completedAt)
                }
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
        if (command.operation == NaraCollectionRunOperation.BID_NOTICE_LIST) {
            // 접수를 실패 상태로 봉인할 때 이미 완료된 조회 그룹의 근거는 함께 보존한다.
            coverageCompletionPort.recordVerifiedGroupsAfterOperationLock(command.collectionRunId, command.failedAt)
        }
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

    /** 이번 업종 수집의 정상·실패 근거를 계산해 공식 목록과 작업 상태를 한 트랜잭션에서 확정한다. */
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

        val evidence = licenseLimitEvidenceReader.lockAndRead(collectionRunId)
        val plan = licenseLimitPublicationPlanner.plan(evidence)
        licenseLimitPublicationStore.store(plan, completedAt)
        val publishedNoticeIds =
            plan.transitions
                .filter { it.publication is BidNoticeRestrictionPublication.Publish }
                .map { it.bidNoticeId }
                .toSet()
        if (publishedNoticeIds.isNotEmpty()) {
            licenseLimitIndustryIndexPort.synchronize(
                BidNoticeLicenseLimitIndustryIndexSyncCommand(
                    bidNoticeIds = publishedNoticeIds,
                    synchronizedAt = completedAt,
                ),
            )
        }
        // 이번 실행의 결과 집계는 기존 게시보다 오래되었는지와 무관하게 유지한다.
        val outcomes = plan.observations.operationOutcomesByNoticeId.values
        val hasRowsCount = outcomes.count { it == BidNoticeEnrichmentStatus.HAS_ROWS }
        val preserveCount =
            outcomes.count {
                it == BidNoticeEnrichmentStatus.FETCH_FAILED || it == BidNoticeEnrichmentStatus.UNKNOWN
            }
        val allEffectiveNoticesFailed = outcomes.isNotEmpty() && preserveCount == outcomes.size
        val allSourceJobsFailed = readiness.totalCount > 0 && readiness.failedCount == readiness.totalCount
        val hasRawPartialFailure =
            readiness.partiallyProcessedCount > 0 || readiness.failedCount > 0 || readiness.failedItemCount > 0
        val operationStatus =
            when {
                allEffectiveNoticesFailed || (outcomes.isEmpty() && allSourceJobsFailed) ->
                    NaraCollectionRunOperationStatus.FAILED
                preserveCount > 0 || hasRawPartialFailure -> NaraCollectionRunOperationStatus.PARTIALLY_FAILED
                else -> NaraCollectionRunOperationStatus.COMPLETED
            }

        updateOperation(
            operation = operation,
            status = operationStatus,
            totalCount = noticeIds.size,
            fetchedCount = hasRowsCount,
            sourcePayloadCount = Math.toIntExact(readiness.totalCount),
            completedAt = completedAt,
            errorCode = if (operationStatus == NaraCollectionRunOperationStatus.FAILED) LICENSE_LIMIT_ALL_FAILED else null,
            errorMessage =
                if (preserveCount > 0 || hasRawPartialFailure) {
                    "업종 제한 일부 처리에 실패했으며 정상 hierarchy는 우선 게시하고 실패 결과는 마지막 정상 값을 보존했습니다. " +
                        "preservedNoticeCount=$preserveCount, staleNoticeCount=${plan.staleNoticeIds.size}, " +
                        "partiallyProcessedCount=${readiness.partiallyProcessedCount}, " +
                        "failedJobCount=${readiness.failedCount}, failedItemCount=${readiness.failedItemCount}"
                } else {
                    null
                },
        )
        storeRestrictionCounts(operation, outcomes, Math.toIntExact(readiness.failedItemCount))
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

        val evidence = participationRegionEvidenceReader.lockAndRead(collectionRunId)
        val plan = participationRegionPublicationPlanner.plan(evidence)
        participationRegionPublicationStore.store(plan, completedAt)
        // 이번 실행의 결과 집계는 기존 게시보다 오래되었는지와 무관하게 유지한다.
        val outcomes = plan.observations.operationOutcomesByNoticeId.values
        val hasRowsCount = outcomes.count { it == BidNoticeEnrichmentStatus.HAS_ROWS }
        val preserveCount =
            outcomes.count {
                it == BidNoticeEnrichmentStatus.FETCH_FAILED || it == BidNoticeEnrichmentStatus.UNKNOWN
            }
        val allEffectiveNoticesFailed = outcomes.isNotEmpty() && preserveCount == outcomes.size
        val allSourceJobsFailed =
            readiness.totalCount > 0 && readiness.failedCount == readiness.totalCount
        val hasRawPartialFailure =
            readiness.partiallyProcessedCount > 0 ||
                readiness.failedCount > 0 ||
                readiness.failedItemCount > 0
        val operationStatus =
            when {
                allEffectiveNoticesFailed || (outcomes.isEmpty() && allSourceJobsFailed) ->
                    NaraCollectionRunOperationStatus.FAILED
                preserveCount > 0 || hasRawPartialFailure -> NaraCollectionRunOperationStatus.PARTIALLY_FAILED
                else -> NaraCollectionRunOperationStatus.COMPLETED
            }

        updateOperation(
            operation = operation,
            status = operationStatus,
            totalCount = noticeIds.size,
            fetchedCount = hasRowsCount,
            sourcePayloadCount = Math.toIntExact(readiness.totalCount),
            completedAt = completedAt,
            errorCode = if (operationStatus == NaraCollectionRunOperationStatus.FAILED) PARTICIPATION_REGION_ALL_FAILED else null,
            errorMessage =
                if (preserveCount > 0 || hasRawPartialFailure) {
                    "참가가능지역 일부 처리에 실패했으며 공고별 정상 행은 우선 게시하고 실패 결과는 마지막 정상 값을 보존했습니다. " +
                        "preservedNoticeCount=$preserveCount, staleNoticeCount=${plan.staleNoticeIds.size}, " +
                        "partiallyProcessedCount=${readiness.partiallyProcessedCount}, " +
                        "failedJobCount=${readiness.failedCount}, failedItemCount=${readiness.failedItemCount}"
                } else {
                    null
                },
        )
        storeRestrictionCounts(operation, outcomes, Math.toIntExact(readiness.failedItemCount))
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
            targetSummary.selectedTargetCount > 0L &&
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
            targetSummary.selectedTargetCount < 0 ||
            (targetSummary.selectedTargetCount == 0L && !targetSummary.initialEmptySelection) ||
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
     * 공고와 원문 처리 Job이 없는 것을 확인한 경로에서 참가가능지역 완료 집계를 0건으로 고정한다.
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
        if (operation.operation in setOf("LICENSE_LIMIT", "PARTICIPATION_REGION")) storeRestrictionCounts(operation, emptyList(), 0)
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

    /** 원문 요청이 없거나 아직 처리 중인 Job이 있으면 완료 요청을 거부한다. */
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
        if (readiness.terminalCount != readiness.totalCount) {
            persistenceError(
                "참가가능지역 원문 처리 Job의 완료 상태 집계가 일치하지 않습니다. " +
                    "terminalCount=${readiness.terminalCount}, totalCount=${readiness.totalCount}",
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
     * 공고와 원문이 없는 것을 확인한 경로에서 보강 작업을 완료하고 제한 종류의 완료 집계를 0건으로 고정한다.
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
        if (operation.operation in setOf("LICENSE_LIMIT", "PARTICIPATION_REGION")) storeRestrictionCounts(operation, emptyList(), 0)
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

    /** 이번 실행의 결과와 실패 item 수를 같은 완료 transaction에 고정해 이후 진단이나 중복 요청과 분리한다. */
    private fun storeRestrictionCounts(
        operation: NaraCollectionRunOperationsRecord,
        outcomes: Collection<BidNoticeEnrichmentStatus>,
        failedItemCount: Int,
    ) {
        dsl
            .update(NARA_COLLECTION_RUN_OPERATIONS)
            .set(NARA_COLLECTION_RUN_OPERATIONS.RESTRICTION_HAS_ROWS_COUNT, outcomes.count { it == BidNoticeEnrichmentStatus.HAS_ROWS })
            .set(NARA_COLLECTION_RUN_OPERATIONS.RESTRICTION_NO_ROWS_COUNT, outcomes.count { it == BidNoticeEnrichmentStatus.NO_ROWS })
            .set(NARA_COLLECTION_RUN_OPERATIONS.RESTRICTION_FAILED_ITEM_COUNT, failedItemCount)
            .where(NARA_COLLECTION_RUN_OPERATIONS.ID.eq(operation.idOrThrow()))
            .execute()
    }

    /** 새 제한 완료 집계는 저장 snapshot을 반환하고, 미기록 과거·직접 실패 경로만 기존 조회를 유지한다. */
    private fun completeResult(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
        bidResultCompletion: BidNoticeResultCompletionRecord?,
        duplicate: Boolean,
    ): NaraCollectionRunOperationCompleteSaveResult {
        val run = findRunById(collectionRunId) ?: persistenceError("수집 실행 묶음을 다시 조회할 수 없습니다. id=$collectionRunId")
        val operationRow = findOperation(collectionRunId, operation) ?: persistenceError("수집 작업을 다시 조회할 수 없습니다. operation=$operation")
        val countSnapshot =
            listOf(operationRow.restrictionHasRowsCount, operationRow.restrictionNoRowsCount, operationRow.restrictionFailedItemCount)
        require(countSnapshot.all { it == null } || countSnapshot.all { it != null }) { "제한 완료 집계가 일부만 저장되었습니다." }
        val hasSnapshot = countSnapshot.all { it != null }
        val totalNoticeCount =
            if (hasSnapshot) {
                operationRow.totalCount ?: persistenceError(
                    "제한 완료 공고 수가 없습니다.",
                )
            } else {
                countRunNotices(collectionRunId)
            }
        val hasRowsCount =
            if (hasSnapshot) {
                operationRow.restrictionHasRowsCount!!
            } else {
                operation.toEnrichmentType()?.let { enrichmentType ->
                    countEnrichmentStatuses(collectionRunId, enrichmentType, BidNoticeEnrichmentStatus.HAS_ROWS)
                } ?: 0
            }
        val noRowsCount =
            if (hasSnapshot) {
                operationRow.restrictionNoRowsCount!!
            } else {
                operation.toEnrichmentType()?.let { enrichmentType ->
                    countEnrichmentStatuses(collectionRunId, enrichmentType, BidNoticeEnrichmentStatus.NO_ROWS)
                } ?: 0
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
                if (hasSnapshot) {
                    operationRow.restrictionFailedItemCount!!
                } else {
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
                    }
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

    private companion object {
        private const val COLLECTION_RUN_KEY_LOCK_SEED = 0x4D4154454E415241L
        private const val BASE_AMOUNT_EXTERNAL_CALL_ALL_FAILED = "BASE_AMOUNT_EXTERNAL_CALL_ALL_FAILED"
        private const val BASE_AMOUNT_EXTERNAL_CALL_ALL_FAILED_MESSAGE =
            "기초금액 자동 재확인 대상의 나라장터 호출이 모두 실패했습니다."
        private const val BID_RESULT_FAILURE_CODE = "BID_RESULT_ALL_WORKLOAD_FAILED"
        private const val PARTICIPATION_REGION_ALL_FAILED = "PARTICIPATION_REGION_ALL_NOTICES_FAILED"
        private const val LICENSE_LIMIT_ALL_FAILED = "LICENSE_LIMIT_ALL_NOTICES_FAILED"
    }
}
