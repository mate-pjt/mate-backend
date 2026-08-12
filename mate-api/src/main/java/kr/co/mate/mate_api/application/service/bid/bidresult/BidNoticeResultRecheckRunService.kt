package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunCreateResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunTarget
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDueGroup
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckRunPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckRunRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultRecheckSnapshotInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultRecheckTargetInsertItem
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** due recheck state 선정부터 Run, SUMMARY target과 reservation 저장까지 원자적으로 수행한다. */
@Service
class BidNoticeResultRecheckRunService(
    private val collectionRunPort: NaraCollectionRunPort,
    private val recheckRunPort: BidNoticeResultRecheckRunPort,
    private val clock: Clock,
) : BidNoticeResultRecheckRunCreateUseCase {
    @Transactional
    override fun create(command: BidNoticeResultRecheckRunCreateCommand): BidNoticeResultRecheckRunCreateResult {
        val normalized = command.copy(collectionRunKey = command.collectionRunKey.trim())
        validate(normalized)
        collectionRunPort.lockCollectionRunKey(normalized.collectionRunKey)
        recheckRunPort.findRunByKey(normalized.collectionRunKey)?.let { return it.toResult(normalized, duplicate = true) }

        val createdAt = OffsetDateTime.now(clock)
        val selected = recheckRunPort.lockAndFindDueGroups(createdAt, normalized.limit)
        val run =
            collectionRunPort.saveIfAbsent(
                NaraCollectionRunSaveCommand(
                    collectionRunKey = normalized.collectionRunKey,
                    collectionMode = NaraCollectionMode.INCREMENTAL,
                    windowStart = normalized.windowStart,
                    windowEnd = normalized.windowEnd,
                    operations = listOf(NaraCollectionRunOperation.BID_RESULT),
                    startedAt = createdAt,
                ),
            )
        if (run.duplicate) return requiredRun(normalized.collectionRunKey).toResult(normalized, duplicate = true)

        val insertItems = selected.map { it.toInsertItem(run.collectionRunId) }
        val targets =
            recheckRunPort.insertSnapshot(
                BidNoticeResultRecheckSnapshotInsertCommand(
                    collectionRunId = run.collectionRunId,
                    requestedLimit = normalized.limit,
                    targets = insertItems,
                    createdAt = createdAt,
                ),
            )
        return run.toCreatedResult(normalized, selected, targets)
    }

    private fun validate(command: BidNoticeResultRecheckRunCreateCommand) {
        if (command.collectionRunKey.isBlank() || command.collectionRunKey.length > MAX_COLLECTION_RUN_KEY_LENGTH) {
            invalidInput("collectionRunKey는 1자 이상 250자 이하여야 합니다.")
        }
        if (command.windowStart.isAfter(command.windowEnd)) invalidInput("windowStart는 windowEnd보다 늦을 수 없습니다.")
        if (command.limit !in 1..MAX_TARGET_LIMIT) invalidInput("limit은 1 이상 100 이하여야 합니다.")
    }

    private fun BidNoticeResultDueGroup.toInsertItem(collectionRunId: Long): BidNoticeResultRecheckTargetInsertItem {
        val sourceOperation = summaryOperation(businessType)
        return BidNoticeResultRecheckTargetInsertItem(
            group = this,
            sourceOperation = sourceOperation,
            requestKey =
                BidNoticeResultRecheckRequestKey.create(
                    collectionRunId,
                    sourceOperation,
                    bidNoticeId,
                    phase,
                    selectedNextCheckAt,
                ),
        )
    }

    private fun BidNoticeResultRecheckRunRecord.toResult(
        command: BidNoticeResultRecheckRunCreateCommand,
        duplicate: Boolean,
    ): BidNoticeResultRecheckRunCreateResult {
        if (deletedAt != null || collectionMode != NaraCollectionMode.INCREMENTAL) {
            conflict("기존 collectionRunKey가 활성 BID_RESULT 재확인 Run 계약과 일치하지 않습니다.")
        }
        if (!windowStart.toInstant().equals(command.windowStart.toInstant()) ||
            !windowEnd.toInstant().equals(command.windowEnd.toInstant()) ||
            operationCount != 1 ||
            operationStatus == null ||
            requestedLimit != command.limit
        ) {
            conflict("기존 collectionRunKey의 window, operation 또는 limit이 현재 요청과 다릅니다.")
        }
        val targetCount = selectedTargetCount ?: consistencyError("기존 BID_RESULT 재확인 Run marker가 없습니다.")
        val stateCount = selectedRecheckStateCount ?: consistencyError("기존 BID_RESULT 재확인 state count가 없습니다.")
        validateStoredSnapshot(targetCount, stateCount, targets)
        return BidNoticeResultRecheckRunCreateResult(
            collectionRunId = collectionRunId,
            collectionRunKey = collectionRunKey,
            operation = NaraCollectionRunOperation.BID_RESULT,
            runStatus = runStatus,
            operationStatus = operationStatus,
            selectedTargetCount = targetCount,
            selectedRecheckStateCount = stateCount,
            targets = targets.map { it.toInputResult() },
            duplicate = duplicate,
        )
    }

    private fun NaraCollectionRunSaveResult.toCreatedResult(
        command: BidNoticeResultRecheckRunCreateCommand,
        selected: List<BidNoticeResultDueGroup>,
        targets: List<BidNoticeResultRecheckTargetRecord>,
    ): BidNoticeResultRecheckRunCreateResult {
        val operation = operations.singleOrNull()
        if (operation?.operation != NaraCollectionRunOperation.BID_RESULT || selected.size != targets.size) {
            consistencyError("생성한 BID_RESULT 재확인 Run과 target snapshot이 일치하지 않습니다.")
        }
        val stateCount = selected.sumOf { it.states.size }
        validateStoredSnapshot(targets.size, stateCount, targets)
        return BidNoticeResultRecheckRunCreateResult(
            collectionRunId = collectionRunId,
            collectionRunKey = command.collectionRunKey,
            operation = NaraCollectionRunOperation.BID_RESULT,
            runStatus = status,
            operationStatus = operation.status,
            selectedTargetCount = targets.size,
            selectedRecheckStateCount = stateCount,
            targets = targets.map { it.toInputResult() },
            duplicate = false,
        )
    }

    private fun validateStoredSnapshot(
        targetCount: Int,
        stateCount: Int,
        targets: List<BidNoticeResultRecheckTargetRecord>,
    ) {
        if (targetCount != targets.size || stateCount != targets.sumOf { it.reservedStateCount }) {
            consistencyError("BID_RESULT 재확인 marker count와 저장 snapshot이 일치하지 않습니다.")
        }
        if (targets.distinctBy(BidNoticeResultRecheckTargetRecord::bidNoticeId).size != targets.size ||
            targets.distinctBy(BidNoticeResultRecheckTargetRecord::requestKey).size != targets.size
        ) {
            consistencyError("BID_RESULT 재확인 snapshot의 공고 또는 requestKey가 중복됐습니다.")
        }
        targets.forEach { target ->
            val expectedOperation = summaryOperation(target.businessType)
            val expectedKey =
                BidNoticeResultRecheckRequestKey.create(
                    target.collectionRunId,
                    expectedOperation,
                    target.bidNoticeId,
                    target.phase,
                    target.selectedNextCheckAt,
                )
            if (target.sourceOperation != expectedOperation || target.requestKey != expectedKey || target.reservedStateCount <= 0) {
                consistencyError("저장된 BID_RESULT 재확인 target의 operation, requestKey 또는 state count가 올바르지 않습니다.")
            }
        }
    }

    private fun summaryOperation(businessType: BidType): BidNoticeResultSourceOperation =
        when (businessType) {
            BidType.CONSTRUCTION -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK
            BidType.GOODS -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_THNG
            BidType.SERVICE -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_SERVC
        }

    private fun BidNoticeResultRecheckTargetRecord.toInputResult() =
        BidNoticeResultRecheckRunTarget(
            targetId,
            bidNoticeId,
            bidNoticeNo,
            bidNoticeOrder,
            businessType,
            sourceOperation,
            phase,
            selectedBaseOpenAt,
            selectedNextCheckAt,
            requestKey,
        )

    private fun requiredRun(collectionRunKey: String): BidNoticeResultRecheckRunRecord =
        recheckRunPort.findRunByKey(collectionRunKey)
            ?: consistencyError("저장한 BID_RESULT 재확인 Run과 snapshot을 다시 조회할 수 없습니다.")

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val MAX_COLLECTION_RUN_KEY_LENGTH = 250
        const val MAX_TARGET_LIMIT = 100
    }
}
