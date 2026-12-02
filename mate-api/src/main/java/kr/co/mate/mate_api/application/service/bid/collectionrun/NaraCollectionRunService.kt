package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunBidResultCompletionSummary
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunBidResultPayloadSummary
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunBidResultPhaseSummary
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunBidResultStage
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunBidResultTargetSummary
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunTargetSummary
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunOutcomeSummary
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultCompletionRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOperationSnapshot
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPhaseSnapshot
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultReadinessPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetOutcomeSummary
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteLinkagePort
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
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStageDecision
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStagePolicy
import kr.co.mate.mate_api.application.service.bid.collectioncoverage.NaraCollectionCoverageService
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime

private val ERROR_CODE_PATTERN = Regex("[A-Z][A-Z0-9_.-]{0,99}")

/**
 * 나라장터 수집 실행 생성·완료와 작업 완료 준비 상태 조회를 조립하는 application service다.
 */
@Service
@Transactional(readOnly = true)
class NaraCollectionRunService(
    private val port: NaraCollectionRunPort,
    private val operationPublicationCoordinator: NaraCollectionRunOperationPublicationCoordinator,
    private val readinessContextPort: NaraCollectionRunOperationReadinessContextPort,
    private val runTargetPort: BidNoticeBaseAmountCollectionRunTargetPort,
    private val purchaseItemCollectionPort: BidNoticePurchaseItemCollectionPort,
    private val sourcePayloadJobReadinessPort: NaraSourcePayloadJobReadinessPort,
    private val bidNoticeResultReadinessPort: BidNoticeResultReadinessPort,
    private val bidNoticeResultStagePolicy: BidNoticeResultStagePolicy,
    private val clock: Clock,
    private val coverageService: NaraCollectionCoverageService,
    private val rangeLinks: NaraRangeWriteLinkagePort,
    private val rangeFence: NaraRangeWriteFenceService,
) : NaraCollectionRunCreateUseCase,
    NaraCollectionRunOperationCompleteUseCase,
    NaraCollectionRunOperationFailureUseCase,
    NaraCollectionRunOperationReadinessUseCase {
    /**
     * 수집 실행 묶음을 만들고 요청한 작업들을 대기 상태로 등록한다.
     */
    @Transactional
    override fun create(command: NaraCollectionRunCreateCommand): NaraCollectionRunCreateResult {
        // 실행 범위와 선택적 조회 계획이 같은 요청을 뜻하는지 현재 서버 시각으로 확인한다.
        command.validate()

        // 멱등 저장으로 수락한 실행을 찾고 실제 저장된 계획을 생성 응답에 연결한다.
        return port
            .saveIfAbsent(command.toSaveCommand(startedAt = OffsetDateTime.now(clock)))
            .let { saved -> saved.toCreateResult().copy(coveragePlan = coverageService.acceptedPlan(saved.collectionRunId)) }
    }

    /**
     * 입력값을 확인한 뒤 수집 작업 완료와 공고별 실제 시도 기록 반영을 한 작업 단위에서 수행한다.
     *
     * @param command 완료할 수집 실행과 작업
     * @return 확정된 작업·실행 상태와 작업별 결과 집계
     */
    @Transactional
    override fun complete(command: NaraCollectionRunOperationCompleteCommand): NaraCollectionRunOperationCompleteResult {
        if (command.collectionRunId <= 0) {
            invalidInput("collectionRunId는 양수여야 합니다.")
        }
        val context =
            command.rangeOwnership?.let {
                rangeFence.beginForOperationEnd(command.collectionRunId, it, command.operation)
            } ?: run {
                rejectBoundTerminal(command.collectionRunId)
                null
            }

        // 수집 작업 완료와 검증된 공고별 시도 반영을 모두 저장한 뒤 응답에 넣을 대상별 처리 결과를 읽는다.
        val saved = operationPublicationCoordinator.completeAndProject(command.toSaveCommand(completedAt = OffsetDateTime.now(clock)))
        val targetSummary = targetSummary(command.collectionRunId, command.operation)
        context?.let { rangeFence.verifyAfterOperationEnd(it, saved.operationStatus, saved.runStatus) }
        return saved.toCompleteResult(targetSummary).copy(
            coverage =
                if (command.operation ==
                    NaraCollectionRunOperation.BID_NOTICE_LIST
                ) {
                    coverageService.assess(command.collectionRunId)
                } else {
                    null
                },
        )
    }

    /**
     * 실패한 작업과 시작할 수 없게 된 후속 작업을 종료하고 공고별 실제 실패 기록을 한 작업 단위에서 반영한다.
     *
     * @param command 실패할 수집 실행·작업과 안전한 오류 정보
     * @return 확정된 실패 상태와 함께 종료된 후속 작업
     */
    @Transactional
    override fun fail(command: NaraCollectionRunOperationFailureCommand): NaraCollectionRunOperationFailureResult {
        command.validate()
        val context =
            command.rangeOwnership?.let {
                rangeFence.beginForOperationEnd(command.collectionRunId, it, command.operation)
            } ?: run {
                rejectBoundTerminal(command.collectionRunId)
                null
            }

        // 작업 실패와 실제 공고별 실패 기록을 함께 저장해 둘 중 하나만 남지 않게 한다.
        val result =
            operationPublicationCoordinator
                .failAndProject(
                    NaraCollectionRunOperationFailureSaveCommand(
                        collectionRunId = command.collectionRunId,
                        operation = command.operation,
                        errorCode = command.errorCode.trim(),
                        errorMessage = command.errorMessage.trim(),
                        failedAt = OffsetDateTime.now(clock),
                    ),
                ).toFailureResult()
        context?.let { rangeFence.verifyAfterOperationEnd(it, result.operationStatus, result.runStatus) }
        return result
    }

    /** 불변 attempt에 연결된 run은 전용 종료 영수증 경계를 사용한다. unbound의 기존 완료·실패 의미는 유지한다. */
    private fun rejectBoundTerminal(runId: Long) {
        val link = rangeLinks.findRunLink(runId) ?: return
        if (link.attemptId != null) throw MateException(NaraRangeCollectionErrorCode.WRITE_FENCED)
        if (link.reservedRunKey || link.targetId != null) throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
    }

    /** 원문 처리 건수와 수집 종류별 0건 허용 규칙을 함께 확인해 작업을 끝낼 수 있는지 판단한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getReadiness(query: NaraCollectionRunOperationReadinessQuery): NaraCollectionRunOperationReadinessResult {
        validateReadinessQuery(query)
        val context =
            readinessContextPort.findContext(query.collectionRunId, query.operation)
                ?: invalidInput(
                    "수집 실행 묶음이나 등록된 작업을 찾을 수 없습니다. " +
                        "collectionRunId=${query.collectionRunId}, operation=${query.operation}",
                )
        val readiness =
            sourcePayloadJobReadinessPort.findReadiness(
                NaraSourcePayloadJobReadinessQuery(
                    collectionRunId = query.collectionRunId,
                    collectionOperation = query.operation,
                ),
            )
        val targetSummary = targetSummary(query.collectionRunId, query.operation)
        val bidResultSnapshot =
            if (query.operation == NaraCollectionRunOperation.BID_RESULT) {
                bidNoticeResultReadinessPort.findSnapshot(query.collectionRunId)
            } else {
                null
            }
        val bidResultDecision = bidResultSnapshot?.let(bidNoticeResultStagePolicy::evaluate)
        validateReadinessAggregate(readiness)
        validateBidResultJobAggregate(readiness, bidResultSnapshot)
        validateEnrichmentContext(context, readiness)
        if (query.operation == NaraCollectionRunOperation.BASE_AMOUNT) {
            validateAutomaticBaseAmountAggregate(runTargetPort.findOutcomeSummary(query.collectionRunId), readiness)
        }

        // 현재 Job 집계와 같은 snapshot에서 목록 페이지 근거를 읽어 완료 준비 응답에 결합한다.
        val coverage =
            if (query.operation ==
                NaraCollectionRunOperation.BID_NOTICE_LIST
            ) {
                coverageService.assess(query.collectionRunId)
            } else {
                null
            }
        val legacyReady = bidResultDecision?.readyToComplete ?: isReadyToComplete(context, readiness, targetSummary)
        return readiness
            .toResult(
                context = context,
                targetSummary = targetSummary,
                bidResultStage = bidResultSnapshot?.toStage(bidResultDecision ?: internalError("BID_RESULT 단계 판정이 없습니다.")),
                readyToComplete =
                    if (coverage == null ||
                        coverage.status == NaraCollectionCoverageStatus.LEGACY_UNVERIFIED
                    ) {
                        legacyReady
                    } else {
                        legacyReady &&
                            coverage.status == NaraCollectionCoverageStatus.VERIFIED
                    },
            ).copy(coverage = coverage)
    }

    private fun validateReadinessQuery(query: NaraCollectionRunOperationReadinessQuery) {
        if (query.collectionRunId <= 0) invalidInput("collectionRunId는 양수여야 합니다.")
        if (!query.operation.supportsReadiness()) {
            invalidInput("아직 완료 준비 상태 조회를 지원하지 않는 수집 작업입니다. operation=${query.operation}")
        }
    }

    /** 기준 공고가 하나도 없는데 업종·지역 원문 처리 기록이 생긴 모순된 저장 상태를 거부한다. */
    private fun validateEnrichmentContext(
        context: NaraCollectionRunOperationReadinessContext,
        readiness: NaraSourcePayloadJobReadinessResult,
    ) {
        if (
            context.operation.isEnrichmentOperation() &&
            context.noticeCount == 0L &&
            readiness.totalCount > 0L
        ) {
            internalError(
                "기준 공고가 없는 수집 실행에 보강 작업 원문 처리 Job이 존재합니다. " +
                    "collectionRunId=${context.collectionRunId}, operation=${context.operation}, " +
                    "jobCount=${readiness.totalCount}",
            )
        }
    }

    private fun NaraCollectionRunOperation.supportsReadiness(): Boolean =
        when (this) {
            NaraCollectionRunOperation.BID_NOTICE_LIST,
            NaraCollectionRunOperation.LICENSE_LIMIT,
            NaraCollectionRunOperation.PARTICIPATION_REGION,
            NaraCollectionRunOperation.BASE_AMOUNT,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            NaraCollectionRunOperation.BID_RESULT,
            -> true
            else -> false
        }

    private fun NaraCollectionRunOperation.isEnrichmentOperation(): Boolean =
        when (this) {
            NaraCollectionRunOperation.LICENSE_LIMIT,
            NaraCollectionRunOperation.PARTICIPATION_REGION,
            -> true
            else -> false
        }

    /** 데이터베이스가 계산한 원문 처리 상태별 건수와 항목별 건수가 전체 건수와 맞는지 검산한다. */
    private fun validateReadinessAggregate(readiness: NaraSourcePayloadJobReadinessResult) {
        val counts =
            listOf(
                readiness.totalCount,
                readiness.pendingCount,
                readiness.processedCount,
                readiness.partiallyProcessedCount,
                readiness.failedCount,
                readiness.terminalCount,
                readiness.itemCount,
                readiness.succeededItemCount,
                readiness.failedItemCount,
                readiness.excludedItemCount,
                readiness.invalidTerminalItemCountJobCount,
            )
        if (counts.any { it < 0 }) internalError("나라장터 원문 처리 Job 집계에 음수 값이 있습니다. readiness=$readiness")
        if (readiness.pendingCount + readiness.terminalCount != readiness.totalCount) {
            internalError("나라장터 원문 처리 Job의 처리 상태 집계가 일치하지 않습니다. readiness=$readiness")
        }
        if (readiness.failedItemCount > readiness.itemCount) {
            internalError("나라장터 원문 처리 Job의 실패 item 수가 전체 item 수보다 큽니다. readiness=$readiness")
        }
        if (readiness.invalidTerminalItemCountJobCount > 0) {
            internalError("나라장터 원문 처리 Job의 item 처리 건수 등식이 일치하지 않습니다. readiness=$readiness")
        }
    }

    private fun isReadyToComplete(
        context: NaraCollectionRunOperationReadinessContext,
        readiness: NaraSourcePayloadJobReadinessResult,
        targetSummary: NaraCollectionRunTargetSummary?,
    ): Boolean {
        if (readiness.pendingCount > 0) return false
        return when (context.operation) {
            NaraCollectionRunOperation.BID_NOTICE_LIST -> readiness.totalCount > 0
            NaraCollectionRunOperation.LICENSE_LIMIT,
            NaraCollectionRunOperation.PARTICIPATION_REGION,
            -> context.noticeCount == 0L || readiness.totalCount > 0
            NaraCollectionRunOperation.BASE_AMOUNT ->
                targetSummary?.missingTargetCount?.let { it == 0L } ?: (readiness.totalCount > 0)
            NaraCollectionRunOperation.PURCHASE_ITEM ->
                readiness.failedCount == 0L && targetSummary != null && targetSummary.missingTargetCount == 0L
            NaraCollectionRunOperation.BID_RESULT -> internalError("BID_RESULT readiness는 전용 단계 정책으로 계산해야 합니다.")
            else -> invalidInput("아직 완료 준비 상태 조회를 지원하지 않는 수집 작업입니다. operation=${context.operation}")
        }
    }

    private fun NaraSourcePayloadJobReadinessResult.toResult(
        context: NaraCollectionRunOperationReadinessContext,
        targetSummary: NaraCollectionRunTargetSummary?,
        bidResultStage: NaraCollectionRunBidResultStage?,
        readyToComplete: Boolean,
    ): NaraCollectionRunOperationReadinessResult =
        NaraCollectionRunOperationReadinessResult(
            collectionRunId = context.collectionRunId,
            operation = context.operation,
            sourcePayloadCount = totalCount,
            pendingPayloadCount = pendingCount,
            processedPayloadCount = processedCount,
            partiallyProcessedPayloadCount = partiallyProcessedCount,
            failedPayloadCount = failedCount,
            itemCount = itemCount,
            failedItemCount = failedItemCount,
            targetSummary = targetSummary,
            bidResultStage = bidResultStage,
            readyToComplete = readyToComplete,
        )

    private fun validateBidResultJobAggregate(
        readiness: NaraSourcePayloadJobReadinessResult,
        snapshot: BidNoticeResultOperationSnapshot?,
    ) {
        if (snapshot == null) return
        if (
            readiness.totalCount != snapshot.totalPayloads.sourcePayloadCount ||
            readiness.pendingCount != snapshot.totalPayloads.pendingPayloadCount ||
            readiness.processedCount != snapshot.totalPayloads.processedPayloadCount ||
            readiness.partiallyProcessedCount != snapshot.totalPayloads.partiallyProcessedPayloadCount ||
            readiness.failedCount != snapshot.totalPayloads.failedPayloadCount ||
            readiness.itemCount != snapshot.itemCount ||
            readiness.failedItemCount != snapshot.failedItemCount
        ) {
            internalError("공통 Job 집계와 BID_RESULT 전용 집계가 일치하지 않습니다. readiness=$readiness, snapshot=$snapshot")
        }
    }

    private fun BidNoticeResultOperationSnapshot.toStage(decision: BidNoticeResultStageDecision) =
        NaraCollectionRunBidResultStage(
            readyToFinalizeDetailTargets = decision.readyToFinalizeDetailTargets,
            detailTargetsFinalized = decision.detailTargetsFinalized,
            selectedDetailTargetCount = detailMarkerSelectedTargetCount,
            summary = summary.toResult(),
            detail = detail.toResult(),
        )

    private fun BidNoticeResultPhaseSnapshot.toResult() =
        NaraCollectionRunBidResultPhaseSummary(
            targets =
                NaraCollectionRunBidResultTargetSummary(
                    targets.selectedTargetCount,
                    targets.pendingTargetCount,
                    targets.sourcePayloadReceivedTargetCount,
                    targets.noDataTargetCount,
                    targets.externalCallFailedTargetCount,
                    targets.noticeDeletedTargetCount,
                ),
            payloads =
                NaraCollectionRunBidResultPayloadSummary(
                    payloads.sourcePayloadCount,
                    payloads.pendingPayloadCount,
                    payloads.processedPayloadCount,
                    payloads.partiallyProcessedPayloadCount,
                    payloads.failedPayloadCount,
                ),
        )

    private fun validateAutomaticBaseAmountAggregate(
        targetSummary: BidNoticeBaseAmountCollectionRunOutcomeSummary?,
        readiness: NaraSourcePayloadJobReadinessResult,
    ) {
        if (targetSummary == null) return
        if (readiness.totalCount != targetSummary.sourcePayloadReceivedTargetCount) {
            internalError(
                "자동 BASE_AMOUNT snapshot 원문 도착 수와 Processing Job 수가 일치하지 않습니다. " +
                    "targetSummary=$targetSummary, jobCount=${readiness.totalCount}",
            )
        }
    }

    private fun BidNoticeBaseAmountCollectionRunOutcomeSummary.validated(): BidNoticeBaseAmountCollectionRunOutcomeSummary {
        if (
            selectedTargetCount < 0 ||
            (selectedTargetCount == 0L && !initialEmptySelection) ||
            sourcePayloadReceivedTargetCount < 0 ||
            externalCallFailedTargetCount < 0 ||
            missingTargetCount < 0 ||
            selectedTargetCount != sourcePayloadReceivedTargetCount + externalCallFailedTargetCount + missingTargetCount
        ) {
            internalError("자동 BASE_AMOUNT snapshot 대상 결과 집계가 올바르지 않습니다. targetSummary=$this")
        }
        return this
    }

    private fun BidNoticeBaseAmountCollectionRunOutcomeSummary.toResult() =
        NaraCollectionRunTargetSummary(
            selectedTargetCount = selectedTargetCount,
            sourcePayloadReceivedTargetCount = sourcePayloadReceivedTargetCount,
            externalCallFailedTargetCount = externalCallFailedTargetCount,
            skippedTargetCount = 0,
            missingTargetCount = missingTargetCount,
        )

    private fun targetSummary(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): NaraCollectionRunTargetSummary? =
        when (operation) {
            NaraCollectionRunOperation.BASE_AMOUNT -> runTargetPort.findOutcomeSummary(collectionRunId)?.validated()?.toResult()
            NaraCollectionRunOperation.PURCHASE_ITEM ->
                purchaseItemCollectionPort.findSummary(collectionRunId).let {
                    if (it.selectedTargetCount < 0 ||
                        it.sourcePayloadReceivedTargetCount < 0 ||
                        it.externalCallFailedTargetCount < 0 ||
                        it.skippedTargetCount < 0 ||
                        it.missingTargetCount < 0 ||
                        it.selectedTargetCount !=
                        it.sourcePayloadReceivedTargetCount +
                        it.externalCallFailedTargetCount +
                        it.skippedTargetCount +
                        it.missingTargetCount
                    ) {
                        internalError("PURCHASE_ITEM target 집계가 올바르지 않습니다. summary=$it")
                    }
                    NaraCollectionRunTargetSummary(
                        it.selectedTargetCount,
                        it.sourcePayloadReceivedTargetCount,
                        it.externalCallFailedTargetCount,
                        it.skippedTargetCount,
                        it.missingTargetCount,
                    )
                }
            else -> null
        }

    /** 기본 실행 입력과 선택적 계획의 시간 경계를 검산하며, 미래 조회를 미리 인증할 수 있는 입력은 거절한다. */
    private fun NaraCollectionRunCreateCommand.validate() {
        if (collectionRunKey.isBlank()) {
            invalidInput("collectionRunKey는 비어 있을 수 없습니다.")
        }
        if (operations.isEmpty()) {
            invalidInput("operations는 하나 이상 필요합니다.")
        }
        if (operations.distinct().size != operations.size) {
            invalidInput("operations에는 같은 작업을 중복해서 넣을 수 없습니다.")
        }
        if (windowStart.isAfter(windowEnd)) {
            invalidInput("windowStart는 windowEnd보다 늦을 수 없습니다.")
        }
        coverage?.toPlan()?.let { plan ->
            // 기존 run은 inclusive 초 단위 종료를 유지하고 새 계획만 반개구간으로 비교한다.
            if (NaraCollectionRunOperation.BID_NOTICE_LIST !in operations ||
                plan.windowStart != windowStart.toInstant() ||
                plan.windowEndExclusive.minusSeconds(1) != windowEnd.toInstant()
            ) {
                throw MateException(NaraCollectionCoverageErrorCode.INVALID_PLAN)
            }
            // 미래 범위를 미리 조회한 빈 페이지가 시간이 지난 뒤 완료 증거로 쓰이는 것을 막는다.
            if (plan.windowEndExclusive.isAfter(Instant.now(clock))) {
                throw MateException(NaraCollectionCoverageErrorCode.INVALID_PLAN)
            }
        }
    }

    private fun NaraCollectionRunOperationFailureCommand.validate() {
        if (collectionRunId <= 0) invalidInput("collectionRunId는 양수여야 합니다.")
        val normalizedErrorCode = errorCode.trim()
        val normalizedErrorMessage = errorMessage.trim()
        if (!ERROR_CODE_PATTERN.matches(normalizedErrorCode)) {
            invalidInput("errorCode는 대문자로 시작하고 대문자, 숫자, 점, 밑줄, 하이픈만 사용할 수 있습니다.")
        }
        if (normalizedErrorMessage.isEmpty() || normalizedErrorMessage.length > 1_000) {
            invalidInput("errorMessage는 1자 이상 1000자 이하여야 합니다.")
        }
    }

    private fun NaraCollectionRunCreateCommand.toSaveCommand(startedAt: OffsetDateTime): NaraCollectionRunSaveCommand =
        NaraCollectionRunSaveCommand(
            collectionRunKey = collectionRunKey.trim(),
            collectionMode = collectionMode,
            windowStart = windowStart.toApplicationOffsetDateTime(),
            windowEnd = windowEnd.toApplicationOffsetDateTime(),
            operations = operations.distinct(),
            startedAt = startedAt,
            coverage = coverage?.toPlan(),
        )

    private fun OffsetDateTime.toApplicationOffsetDateTime(): OffsetDateTime = atZoneSameInstant(clock.zone).toOffsetDateTime()

    private fun NaraCollectionRunOperationCompleteCommand.toSaveCommand(
        completedAt: OffsetDateTime,
    ): NaraCollectionRunOperationCompleteSaveCommand =
        NaraCollectionRunOperationCompleteSaveCommand(
            collectionRunId = collectionRunId,
            operation = operation,
            completedAt = completedAt,
        )

    private fun NaraCollectionRunSaveResult.toCreateResult(): NaraCollectionRunCreateResult =
        NaraCollectionRunCreateResult(
            collectionRunId = collectionRunId,
            collectionRunKey = collectionRunKey,
            status = status,
            operations = operations.map { it.toOperationResult() },
            duplicate = duplicate,
        )

    private fun NaraCollectionRunOperationSaveResult.toOperationResult(): NaraCollectionRunOperationResult =
        NaraCollectionRunOperationResult(
            operation = operation,
            status = status,
        )

    private fun NaraCollectionRunOperationCompleteSaveResult.toCompleteResult(
        targetSummary: NaraCollectionRunTargetSummary?,
    ): NaraCollectionRunOperationCompleteResult =
        NaraCollectionRunOperationCompleteResult(
            collectionRunId = collectionRunId,
            runStatus = runStatus,
            operation = operation,
            operationStatus = operationStatus,
            totalNoticeCount = totalNoticeCount,
            hasRowsCount = hasRowsCount,
            noRowsCount = noRowsCount,
            failedCount = failedCount,
            targetSummary = targetSummary,
            bidResultSummary = bidResultCompletion?.toResult(),
            duplicate = duplicate,
        )

    private fun BidNoticeResultCompletionRecord.toResult() =
        NaraCollectionRunBidResultCompletionSummary(
            selectedDetailTargetCount = snapshot.detailMarkerSelectedTargetCount ?: 0,
            summaryTargets = snapshot.summary.targets.toResult(),
            detailTargets = snapshot.detail.targets.toResult(),
            sourcePayloadCount = snapshot.totalPayloads.sourcePayloadCount,
            processedPayloadCount = snapshot.totalPayloads.processedPayloadCount,
            partiallyProcessedPayloadCount = snapshot.totalPayloads.partiallyProcessedPayloadCount,
            failedPayloadCount = snapshot.totalPayloads.failedPayloadCount,
            itemCount = snapshot.itemCount,
            failedItemCount = snapshot.failedItemCount,
        )

    private fun BidNoticeResultTargetOutcomeSummary.toResult() =
        NaraCollectionRunBidResultTargetSummary(
            selectedTargetCount,
            pendingTargetCount,
            sourcePayloadReceivedTargetCount,
            noDataTargetCount,
            externalCallFailedTargetCount,
            noticeDeletedTargetCount,
        )

    private fun NaraCollectionRunOperationFailureSaveResult.toFailureResult(): NaraCollectionRunOperationFailureResult =
        NaraCollectionRunOperationFailureResult(
            collectionRunId = collectionRunId,
            runStatus = runStatus,
            operation = operation,
            operationStatus = operationStatus,
            skippedOperations = skippedOperations,
            abortedOperations = abortedOperations,
            duplicate = duplicate,
        )

    private fun invalidInput(message: String): Nothing =
        throw MateException(
            GlobalErrorCode.INVALID_INPUT_VALUE,
            message,
        )

    private fun internalError(message: String): Nothing =
        throw MateException(
            GlobalErrorCode.INTERNAL_SERVER_ERROR,
            message,
        )
}
