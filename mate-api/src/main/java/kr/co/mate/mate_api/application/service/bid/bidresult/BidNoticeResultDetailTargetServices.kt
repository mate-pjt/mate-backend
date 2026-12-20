package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultDetailTargetSnapshotResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultDetailTargetSnapshotUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultTargetFailureReportCommand
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultTargetFailureReportResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultTargetFailureReportUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultUnresolvedTarget
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultUnresolvedTargetQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultUnresolvedTargetsResult
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailTargetSnapshotPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFailureTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetFailurePort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultUnresolvedTargetQueryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultFailureInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

@Service
class BidNoticeResultDetailTargetSnapshotService(
    private val port: BidNoticeResultDetailTargetSnapshotPort,
    private val policy: BidNoticeResultDetailTargetSelectionPolicy,
    private val clock: Clock,
    private val fence: NaraRangeWriteFenceService,
) : BidNoticeResultDetailTargetSnapshotUseCase {
    @Transactional
    override fun create(
        collectionRunId: Long,
        rangeOwnership: NaraRangeWriteOwnership?,
    ): BidNoticeResultDetailTargetSnapshotResult {
        val context = fence.beginForRun(collectionRunId, rangeOwnership, NaraCollectionRunOperation.BID_RESULT)
        val result = createCurrent(collectionRunId)
        fence.verifyBeforeFinish(context)
        return result
    }

    private fun createCurrent(collectionRunId: Long): BidNoticeResultDetailTargetSnapshotResult {
        if (collectionRunId <= 0) invalidInput("collectionRunId는 양수여야 합니다.")
        val context = port.lockContext(collectionRunId) ?: invalidInput("활성 BID_RESULT Collection Run을 찾을 수 없습니다.")
        context.existingMarker?.let {
            val stored = port.validateStoredSnapshot(collectionRunId)
            return result(collectionRunId, stored.selectedTargetCount, duplicate = true)
        }
        if (context.operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            conflict("PENDING BID_RESULT operation만 detail target snapshot을 확정할 수 있습니다.")
        }
        validateSummaryTerminal(
            context.summaryJobStatuses,
            context.summaryTargets.map { it.outcome },
            context.recheckSelectedTargetCount,
            context.windowSummaryPageInvariantViolationCount,
            context.initialSelectedTargetCount,
        )
        val targets = policy.select(collectionRunId, context.discoveries)
        if (targets.size > MAX_DETAIL_TARGET_COUNT) {
            conflict("BID_RESULT detail target은 한 Run에서 최대 $MAX_DETAIL_TARGET_COUNT 건이어야 합니다.")
        }
        val stored = port.insertSnapshot(collectionRunId, targets, OffsetDateTime.now(clock))
        return result(collectionRunId, stored.selectedTargetCount, duplicate = false)
    }

    private fun validateSummaryTerminal(
        jobStatuses: List<String>,
        targetOutcomes: List<String>,
        recheckSelectedTargetCount: Int?,
        windowSummaryPageInvariantViolationCount: Long,
        initialSelectedTargetCount: Int?,
    ) {
        if (jobStatuses.any { it !in TERMINAL_JOB_STATUSES }) conflict("BID_RESULT summary Job 처리가 아직 끝나지 않았습니다.")
        if (targetOutcomes.any { it == PENDING }) conflict("BID_RESULT summary target 원문이 아직 도착하지 않았습니다.")
        if (jobStatuses.isEmpty() && targetOutcomes.isEmpty() && recheckSelectedTargetCount == null && initialSelectedTargetCount == null) {
            conflict("summary 실행 증거나 정상 무작업 recheck marker가 없습니다.")
        }
        if (recheckSelectedTargetCount != null && recheckSelectedTargetCount != targetOutcomes.size) {
            consistencyError("recheck marker count와 SUMMARY target 수가 일치하지 않습니다.")
        }
        if (initialSelectedTargetCount != null &&
            (recheckSelectedTargetCount != null || initialSelectedTargetCount != targetOutcomes.size)
        ) {
            consistencyError("초기 SUMMARY marker count와 target 수 또는 선택 원인이 일치하지 않습니다.")
        }
        if (windowSummaryPageInvariantViolationCount > 0) {
            conflict("BID_RESULT Window summary page가 아직 완결되지 않았거나 최초 page와 일치하지 않습니다.")
        }
    }

    private fun result(
        collectionRunId: Long,
        count: Int,
        duplicate: Boolean,
    ) = BidNoticeResultDetailTargetSnapshotResult(collectionRunId, NaraCollectionRunOperation.BID_RESULT, count, duplicate)

    private companion object {
        const val PENDING = "PENDING"

        // 상세 대상은 요약 원문을 받은 뒤 한 번에 확정하고 나눠 등록할 수 없다. 공고 하나가 결과 1건마다 최대 3개를 더 만들어
        // 분류번호가 수백 개인 유찰 공고 하나만으로 1,400건을 넘는다. 상한에 걸리면 같은 공고가 매 Run 다시 뽑혀 409가 반복된다.
        // 파이프라인은 상세 대상을 10건씩 묶어 mapped task로 수집하므로 Airflow max_map_length(1024) × 10 안으로 맞춘다.
        const val MAX_DETAIL_TARGET_COUNT = 10_000

        val TERMINAL_JOB_STATUSES = setOf("PROCESSED", "PARTIALLY_PROCESSED", "FAILED")
    }
}

@Service
class BidNoticeResultUnresolvedTargetQueryService(
    private val port: BidNoticeResultUnresolvedTargetQueryPort,
) : BidNoticeResultUnresolvedTargetQueryUseCase {
    @Transactional(readOnly = true)
    override fun find(
        collectionRunId: Long,
        afterTargetId: Long?,
        limit: Int,
    ): BidNoticeResultUnresolvedTargetsResult {
        if (collectionRunId <= 0 || (afterTargetId != null && afterTargetId <= 0)) invalidInput("조회 ID는 양수여야 합니다.")
        if (limit !in 1..MAX_LIMIT) invalidInput("limit은 1 이상 $MAX_LIMIT 이하여야 합니다.")
        val page = port.find(collectionRunId, afterTargetId, limit + 1)
        val markerCount = page.markerCount ?: conflict("BID_RESULT detail target snapshot이 아직 확정되지 않았습니다.")
        if (markerCount != page.detailTargetCount) consistencyError("detail marker count와 저장 target 수가 일치하지 않습니다.")
        page.targets.forEach { record ->
            if (record.targetStage != BidNoticeResultTargetStage.DETAIL ||
                record.sourceOperation.targetStage != BidNoticeResultTargetStage.DETAIL ||
                record.sourceOperation.targetBinding == BidNoticeResultTargetBinding.RESULT &&
                (record.bidResultId == null || record.bidClassificationNo == null || record.rebidNo == null) ||
                record.sourceOperation.targetBinding == BidNoticeResultTargetBinding.NOTICE &&
                record.bidResultId != null ||
                !record.sourceOperation.allowedBusinessTypes.contains(record.businessType)
            ) {
                consistencyError("저장된 BID_RESULT unresolved target context가 operation metadata와 모순됩니다.")
            }
        }
        val hasNext = page.targets.size > limit
        val selected = page.targets.take(limit)
        return BidNoticeResultUnresolvedTargetsResult(
            collectionRunId,
            NaraCollectionRunOperation.BID_RESULT,
            selected.map {
                BidNoticeResultUnresolvedTarget(
                    it.targetId,
                    it.sourceOperation.targetBinding,
                    it.sourceOperation,
                    it.businessType,
                    it.bidNoticeId,
                    it.bidNoticeNo,
                    it.bidNoticeOrder,
                    it.bidResultId,
                    it.bidClassificationNo,
                    it.rebidNo,
                    it.directRequestKey,
                )
            },
            selected.lastOrNull()?.targetId?.takeIf { hasNext },
            hasNext,
        )
    }

    private companion object {
        const val MAX_LIMIT = 1000
    }
}

@Service
class BidNoticeResultTargetFailureReportService(
    private val operationPort: NaraCollectionRunOperationAcceptancePort,
    private val failurePort: BidNoticeResultTargetFailurePort,
    private val fence: NaraRangeWriteFenceService,
) : BidNoticeResultTargetFailureReportUseCase {
    @Transactional
    override fun report(command: BidNoticeResultTargetFailureReportCommand): BidNoticeResultTargetFailureReportResult {
        val context = fence.beginForRun(command.collectionRunId, command.rangeOwnership, NaraCollectionRunOperation.BID_RESULT)
        val result = reportCurrent(command)
        fence.verifyBeforeFinish(context)
        return result
    }

    private fun reportCurrent(command: BidNoticeResultTargetFailureReportCommand): BidNoticeResultTargetFailureReportResult {
        validate(command)
        val operationStatus = operationPort.lockForPayloadIngestion(command.collectionRunId, NaraCollectionRunOperation.BID_RESULT)
        val target = failurePort.lockTarget(command.targetId) ?: invalidInput("BID_RESULT target을 찾을 수 없습니다.")
        validateIdentity(command, target)
        if (target.expectedPayloadCount != null && command.failedPageNo > target.expectedPayloadCount) {
            invalidInput("failedPageNo가 target의 기대 page 범위를 벗어났습니다.")
        }
        if (target.outcome == EXTERNAL_FAILED) {
            val existing = failurePort.findFailure(target.targetId) ?: consistencyError("EXTERNAL_FAILED target의 failure evidence가 없습니다.")
            if (existing.targetId != target.targetId || existing.directRequestKey != target.directRequestKey) {
                consistencyError("EXTERNAL_FAILED target과 failure evidence identity가 일치하지 않습니다.")
            }
            return result(command.collectionRunId, target.targetId, existing.id, duplicate = true)
        }
        if (target.outcome != PENDING) conflict("PENDING target에만 외부 실패를 연결할 수 있습니다. outcome=${target.outcome}")
        if (operationStatus != NaraCollectionRunOperationStatus.PENDING) {
            conflict("PENDING BID_RESULT operation에만 신규 외부 실패를 연결할 수 있습니다.")
        }
        val saved =
            failurePort.insertFailure(
                BidNoticeResultFailureInsertCommand(
                    command.targetId,
                    command.directRequestKey,
                    command.failedPageNo,
                    command.errorType.name,
                    command.errorCode.trim(),
                    "나라장터 호출이 최종 실패했습니다. errorType=${command.errorType.name}, errorCode=${command.errorCode.trim()}",
                    command.retryable,
                    command.failedAt,
                ),
            )
        return result(command.collectionRunId, command.targetId, saved.id, duplicate = false)
    }

    private fun validate(command: BidNoticeResultTargetFailureReportCommand) {
        if (command.targetId <= 0 ||
            command.collectionRunId <= 0 ||
            command.failedPageNo <= 0 ||
            command.directRequestKey.isBlank() ||
            command.directRequestKey.length > 250 ||
            !command.errorCode.matches(ERROR_CODE_PATTERN)
        ) {
            invalidInput("BID_RESULT 외부 실패 보고 값이 올바르지 않습니다.")
        }
    }

    private fun validateIdentity(
        command: BidNoticeResultTargetFailureReportCommand,
        target: BidNoticeResultFailureTargetRecord,
    ) {
        if (target.collectionRunId != command.collectionRunId ||
            target.sourceOperation != command.sourceOperation ||
            target.businessType != command.businessType ||
            target.directRequestKey != command.directRequestKey
        ) {
            conflict("BID_RESULT failure와 immutable target identity가 일치하지 않습니다.")
        }
    }

    private fun result(
        runId: Long,
        targetId: Long,
        failureId: Long,
        duplicate: Boolean,
    ) = BidNoticeResultTargetFailureReportResult(
        runId,
        NaraCollectionRunOperation.BID_RESULT,
        targetId,
        EXTERNAL_FAILED,
        failureId,
        duplicate,
    )

    private companion object {
        const val PENDING = "PENDING"
        const val EXTERNAL_FAILED = "EXTERNAL_FAILED"
        val ERROR_CODE_PATTERN = Regex("[A-Z0-9_.:-]{1,100}")
    }
}

private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)

private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
