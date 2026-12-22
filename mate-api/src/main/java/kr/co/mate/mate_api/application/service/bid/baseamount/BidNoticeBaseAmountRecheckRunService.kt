package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunTarget
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionRunTargetInsertItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionRunTargetsInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.query.BidNoticeBaseAmountCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadModel
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 자동 재확인 대상 선택부터 Run snapshot 저장까지 한 transaction에서 처리한다. */
@Service
class BidNoticeBaseAmountRecheckRunService(
    private val collectionTargetPort: BidNoticeBaseAmountCollectionTargetPort,
    private val runTargetPort: BidNoticeBaseAmountCollectionRunTargetPort,
    private val collectionRunPort: NaraCollectionRunPort,
    private val clock: Clock,
) : BidNoticeBaseAmountRecheckRunCreateUseCase {
    @Transactional
    override fun create(command: BidNoticeBaseAmountRecheckRunCreateCommand): BidNoticeBaseAmountRecheckRunCreateResult {
        val normalizedCommand = command.copy(collectionRunKey = command.collectionRunKey.trim())
        validate(normalizedCommand)
        collectionRunPort.lockCollectionRunKey(normalizedCommand.collectionRunKey)
        runTargetPort.findRunByKey(normalizedCommand.collectionRunKey)?.let {
            return it.toResult(normalizedCommand, duplicate = true)
        }

        val now = OffsetDateTime.now(clock)
        val selection =
            collectionTargetPort
                .refreshLockAndFindTargets(BidNoticeBaseAmountCollectionTargetReadQuery(now, normalizedCommand.limit))
        if (selection.missingBidEndDateCount > 0) {
            AppLog.warn(
                log,
                "BASE_AMOUNT_RECHECK_MISSING_BID_END_DATE",
                "마감일과 개찰일이 모두 없어 기초금액 재확인을 끝낼 수 없는 활성 공고가 있습니다. " +
                    "missingCount=${selection.missingBidEndDateCount}",
            )
        }
        val selected = selection.items
        if (selected.isEmpty()) {
            return BidNoticeBaseAmountRecheckRunCreateResult(
                collectionRunId = null,
                collectionRunKey = normalizedCommand.collectionRunKey,
                runStatus = null,
                operationStatus = null,
                targets = emptyList(),
                duplicate = false,
            )
        }

        val run =
            collectionRunPort.saveIfAbsent(
                NaraCollectionRunSaveCommand(
                    collectionRunKey = normalizedCommand.collectionRunKey,
                    collectionMode = NaraCollectionMode.INCREMENTAL,
                    windowStart = normalizedCommand.windowStart,
                    windowEnd = normalizedCommand.windowEnd,
                    operations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
                    startedAt = now,
                ),
            )
        if (run.duplicate) {
            return requiredRun(normalizedCommand.collectionRunKey).toResult(normalizedCommand, duplicate = true)
        }

        val snapshotTargets =
            selected.map { target ->
                BidNoticeBaseAmountCollectionRunTargetInsertItem(
                    bidNoticeId = target.bidNoticeId,
                    targetType = target.targetType,
                    businessType = target.businessType,
                    selectedNextCheckAt = target.nextCheckAt,
                    requestKey =
                        BidNoticeBaseAmountAutomaticRequestKey.create(
                            collectionRunId = run.collectionRunId,
                            targetType = target.targetType,
                            bidNoticeId = target.bidNoticeId,
                            nextCheckAt = target.nextCheckAt,
                        ),
                )
            }
        runTargetPort.insertTargets(
            BidNoticeBaseAmountCollectionRunTargetsInsertCommand(
                collectionRunId = run.collectionRunId,
                targets = snapshotTargets,
                createdAt = now,
            ),
        )
        return run.toCreatedResult(selected, snapshotTargets)
    }

    private fun validate(command: BidNoticeBaseAmountRecheckRunCreateCommand) {
        if (command.collectionRunKey.isBlank() || command.collectionRunKey.length > MAX_COLLECTION_RUN_KEY_LENGTH) {
            invalidInput("collectionRunKey는 1자 이상 250자 이하여야 합니다.")
        }
        if (command.windowStart.isAfter(command.windowEnd)) invalidInput("windowStart는 windowEnd보다 늦을 수 없습니다.")
        if (command.limit !in 1..100) invalidInput("limit은 1 이상 100 이하여야 합니다.")
    }

    private fun BidNoticeBaseAmountCollectionRunRecord.toResult(
        command: BidNoticeBaseAmountRecheckRunCreateCommand,
        duplicate: Boolean,
    ): BidNoticeBaseAmountRecheckRunCreateResult {
        if (collectionMode != NaraCollectionMode.INCREMENTAL) {
            conflict("기존 collectionRunKey의 collectionMode가 자동 재확인 Run 계약과 일치하지 않습니다.")
        }
        if (
            !windowStart.toInstant().equals(command.windowStart.toInstant()) ||
            !windowEnd.toInstant().equals(command.windowEnd.toInstant())
        ) {
            conflict("기존 collectionRunKey의 수집 구간이 자동 재확인 Run 요청과 일치하지 않습니다.")
        }
        if (operationCount != 1 || operationStatus == null) {
            conflict("기존 collectionRunKey가 BASE_AMOUNT 단일 operation 계약과 일치하지 않습니다.")
        }
        if (targets.isEmpty() || targets.size > 100) {
            consistencyError("저장된 자동 재확인 snapshot 대상 수가 올바르지 않습니다.")
        }
        if (targets.distinctBy { it.bidNoticeId to it.targetType }.size != targets.size) {
            consistencyError("저장된 자동 재확인 snapshot에 공고와 대상 유형 중복이 있습니다.")
        }
        if (targets.distinctBy { it.requestKey }.size != targets.size) {
            consistencyError("저장된 자동 재확인 snapshot에 requestKey 중복이 있습니다.")
        }
        targets.forEach { target ->
            val canonical =
                BidNoticeBaseAmountAutomaticRequestKey.create(
                    collectionRunId = collectionRunId,
                    targetType = target.targetType,
                    bidNoticeId = target.bidNoticeId,
                    nextCheckAt = target.selectedNextCheckAt,
                )
            if (target.requestKey != canonical) consistencyError("저장된 자동 재확인 snapshot requestKey가 canonical 형식과 다릅니다.")
        }
        return BidNoticeBaseAmountRecheckRunCreateResult(
            collectionRunId = collectionRunId,
            collectionRunKey = collectionRunKey,
            runStatus = runStatus,
            operationStatus = operationStatus,
            targets =
                targets.map { target ->
                    BidNoticeBaseAmountRecheckRunTarget(
                        bidNoticeId = target.bidNoticeId,
                        bidNtceNo = target.bidNtceNo,
                        bidNtceOrd = target.bidNtceOrd,
                        targetType = target.targetType,
                        businessType = target.businessType,
                        nextCheckAt = target.selectedNextCheckAt,
                        requestKey = target.requestKey,
                    )
                },
            duplicate = duplicate,
        )
    }

    private fun NaraCollectionRunSaveResult.toCreatedResult(
        selected: List<BidNoticeBaseAmountCollectionTargetReadModel>,
        snapshotTargets: List<BidNoticeBaseAmountCollectionRunTargetInsertItem>,
    ): BidNoticeBaseAmountRecheckRunCreateResult {
        val operation = operations.singleOrNull()
        if (operation?.operation != NaraCollectionRunOperation.BASE_AMOUNT) {
            consistencyError("저장한 자동 재확인 Run의 BASE_AMOUNT operation 결과가 올바르지 않습니다.")
        }
        if (selected.size != snapshotTargets.size) {
            consistencyError("저장한 자동 재확인 Run의 선택 대상과 snapshot 대상 수가 일치하지 않습니다.")
        }
        return BidNoticeBaseAmountRecheckRunCreateResult(
            collectionRunId = collectionRunId,
            collectionRunKey = collectionRunKey,
            runStatus = status,
            operationStatus = operation.status,
            targets =
                selected.mapIndexed { index, target ->
                    BidNoticeBaseAmountRecheckRunTarget(
                        bidNoticeId = target.bidNoticeId,
                        bidNtceNo = target.bidNtceNo,
                        bidNtceOrd = target.bidNtceOrd,
                        targetType = target.targetType,
                        businessType = target.businessType,
                        nextCheckAt = target.nextCheckAt,
                        requestKey = snapshotTargets[index].requestKey,
                    )
                },
            duplicate = false,
        )
    }

    private fun requiredRun(collectionRunKey: String): BidNoticeBaseAmountCollectionRunRecord =
        runTargetPort.findRunByKey(collectionRunKey)
            ?: consistencyError("저장한 자동 재확인 Run과 snapshot을 다시 조회할 수 없습니다.")

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        private const val MAX_COLLECTION_RUN_KEY_LENGTH = 250
        private val log = LoggerFactory.getLogger(BidNoticeBaseAmountRecheckRunService::class.java)
    }
}
