package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultProjectionPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarNoRowsCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarProjectionCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultProjectionApplyResult
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultProjectionOutcome
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningProgress
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 한 건의 결과 원문이 기존 저장값보다 최신인지 확인하고 공개 상태 변경이나 정상 0건을 저장한다. */
@Repository
class BidNoticeResultProjectionPersistenceAdapter(
    private val dsl: DSLContext,
    private val sourceStateStore: BidNoticeResultScalarSourceStateStore,
) : BidNoticeResultProjectionPort {
    override fun apply(command: BidNoticeResultScalarProjectionCommand): BidNoticeResultProjectionOutcome {
        val evidence = evidence(command, HAS_ROWS)
        if (command is BidNoticeResultScalarProjectionCommand.Rebid) {
            // 재입찰 원문은 새 미공개 실행이 아니라 직전 실행을 처음 REBID로 바꾼 경우에만 그 직전 결과를 알린다.
            val previousStatus = lockResultStatus(command.previousBidResultId)
            var completedResultIds = emptySet<Long>()
            val decision =
                sourceStateStore.apply(command.previousBidResultId, evidence) {
                    val projectedResult = resolveResult(command)
                    applyProjection(projectedResult.id, command)
                    applyPreviousRebidStatus(command, previousStatus)
                    if (previousStatus == RESULT_NOT_PUBLISHED) {
                        completedResultIds = setOf(command.previousBidResultId)
                    }
                }
            return BidNoticeResultProjectionOutcome(decision, completedResultIds)
        }
        val projectedResult = resolveResult(command)
        var completedResultIds = emptySet<Long>()
        val decision =
            sourceStateStore.apply(projectedResult.id, evidence) {
                val change = applyProjection(projectedResult.id, command)
                if (isFirstPublicResult(projectedResult.inserted, change)) {
                    completedResultIds = setOf(projectedResult.id)
                }
            }
        return BidNoticeResultProjectionOutcome(decision, completedResultIds)
    }

    override fun applyNoRows(command: BidNoticeResultScalarNoRowsCommand): BidNoticeResultProjectionOutcome {
        if (command.bidResultIds.isEmpty()) {
            return BidNoticeResultProjectionOutcome(BidNoticeResultProjectionApplyResult.APPLIED)
        }
        var aggregate = BidNoticeResultProjectionApplyResult.DUPLICATE
        command.bidResultIds.distinct().sorted().forEach { resultId ->
            lockResultStatus(resultId)
            val decision = sourceStateStore.apply(resultId, evidence(command, NO_ROWS)) { applyNoRowsStatus(resultId, command) }
            aggregate = combine(aggregate, decision)
        }
        return BidNoticeResultProjectionOutcome(aggregate)
    }

    /** 신규 여부를 상태와 함께 보존해 처음부터 공개 상태로 생긴 실행도 완료 대상으로 판단할 수 있게 한다. */
    private fun resolveResult(command: BidNoticeResultScalarProjectionCommand): ResolvedResult {
        val inserted =
            dsl
                .insertInto(BID_NOTICE_RESULTS)
                .set(BID_NOTICE_RESULTS.BID_NOTICE_ID, command.resultKey.bidNoticeId)
                .set(BID_NOTICE_RESULTS.BID_CLSFC_NO, command.resultKey.bidClassificationNo)
                .set(BID_NOTICE_RESULTS.RBID_NO, command.resultKey.rebidNo)
                .set(BID_NOTICE_RESULTS.RESULT_STATUS, initialStatus(command))
                .set(BID_NOTICE_RESULTS.CREATED_AT, command.observedAt)
                .set(BID_NOTICE_RESULTS.UPDATED_AT, command.observedAt)
                .onConflictDoNothing()
                .execute() == 1
        val resultId =
            dsl
                .select(BID_NOTICE_RESULTS.ID)
                .from(BID_NOTICE_RESULTS)
                .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(command.resultKey.bidNoticeId))
                .and(BID_NOTICE_RESULTS.BID_CLSFC_NO.eq(command.resultKey.bidClassificationNo))
                .and(BID_NOTICE_RESULTS.RBID_NO.eq(command.resultKey.rebidNo))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne(BID_NOTICE_RESULTS.ID)
                ?: persistenceError("BID_RESULT 실행을 생성하거나 잠글 수 없습니다.")
        return ResolvedResult(resultId, inserted)
    }

    /**
     * 잠근 결과의 이전 상태와 원문 종류로 다음 상태를 정해 저장한다.
     * 반환한 전후 상태는 미공개 결과가 이번 저장으로 처음 공개됐는지 판단하는 데 사용한다.
     */
    private fun applyProjection(
        resultId: Long,
        command: BidNoticeResultScalarProjectionCommand,
    ): ResultStatusChange {
        val currentStatus = lockResultStatus(resultId)
        val nextStatus = nextStatus(currentStatus, command)
        if (command is BidNoticeResultScalarProjectionCommand.OpeningSummary &&
            openingStatus(command.progress) == RESULT_OPENED &&
            currentStatus in TERMINAL_STATUSES
        ) {
            if (currentStatus == RESULT_AWARDED) updateOpeningMessage(resultId, command)
            return ResultStatusChange(currentStatus, currentStatus)
        }
        val update = dsl.update(BID_NOTICE_RESULTS).set(BID_NOTICE_RESULTS.UPDATED_AT, command.observedAt)
        val affected =
            when (command) {
                is BidNoticeResultScalarProjectionCommand.OpeningSummary ->
                    update
                        .set(BID_NOTICE_RESULTS.RESULT_STATUS, nextStatus)
                        .set(BID_NOTICE_RESULTS.ACTUAL_OPEN_AT, command.openedAt)
                        .set(BID_NOTICE_RESULTS.PARTICIPANT_COUNT, command.participantCount)
                        .set(BID_NOTICE_RESULTS.OPENING_RESULT_MESSAGE, command.resultNoticeContents)
                        .where(BID_NOTICE_RESULTS.ID.eq(resultId))
                        .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                        .execute()

                is BidNoticeResultScalarProjectionCommand.FinalAward ->
                    update
                        .set(BID_NOTICE_RESULTS.RESULT_STATUS, nextStatus)
                        .set(BID_NOTICE_RESULTS.PARTICIPANT_COUNT, command.participantCount)
                        .set(BID_NOTICE_RESULTS.WINNER_NAME, command.winnerName)
                        .set(BID_NOTICE_RESULTS.WINNER_BUSINESS_NO, command.winnerBusinessNo)
                        .set(BID_NOTICE_RESULTS.WINNER_CEO_NAME, command.winnerCeoName)
                        .set(BID_NOTICE_RESULTS.WINNER_ADDRESS, command.winnerAddress)
                        .set(BID_NOTICE_RESULTS.WINNER_PHONE, command.winnerPhone)
                        .set(BID_NOTICE_RESULTS.SUCCESSFUL_BID_AMOUNT, command.successfulBidAmount)
                        .set(BID_NOTICE_RESULTS.SUCCESSFUL_BID_RATE, command.successfulBidRate)
                        .set(BID_NOTICE_RESULTS.ACTUAL_OPEN_AT, command.openedAt)
                        .set(BID_NOTICE_RESULTS.SUCCESSFUL_BID_DATE, command.successfulBidDate)
                        .set(BID_NOTICE_RESULTS.SUCCESSFUL_BID_OFFICER, command.successfulBidOfficer)
                        .where(BID_NOTICE_RESULTS.ID.eq(resultId))
                        .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                        .execute()

                is BidNoticeResultScalarProjectionCommand.Failing ->
                    update
                        .set(BID_NOTICE_RESULTS.RESULT_STATUS, nextStatus)
                        .set(BID_NOTICE_RESULTS.FAILING_REASON, command.reason)
                        .where(BID_NOTICE_RESULTS.ID.eq(resultId))
                        .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                        .execute()

                is BidNoticeResultScalarProjectionCommand.Rebid ->
                    update
                        .set(BID_NOTICE_RESULTS.RESULT_STATUS, nextStatus)
                        .set(BID_NOTICE_RESULTS.PLANNED_OPEN_AT, command.openAt)
                        .where(BID_NOTICE_RESULTS.ID.eq(resultId))
                        .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                        .execute()
            }
        if (affected != 1) persistenceError("BID_RESULT scalar projection 반영 건수가 올바르지 않습니다.")
        return ResultStatusChange(currentStatus, nextStatus)
    }

    /** 낙찰이 확정된 뒤 온 개찰 요약은 낙찰 정보를 건드리지 않고 안내 문구만 최신으로 바꾼다. */
    private fun updateOpeningMessage(
        resultId: Long,
        command: BidNoticeResultScalarProjectionCommand.OpeningSummary,
    ) {
        dsl
            .update(BID_NOTICE_RESULTS)
            .set(BID_NOTICE_RESULTS.OPENING_RESULT_MESSAGE, command.resultNoticeContents)
            .set(BID_NOTICE_RESULTS.UPDATED_AT, command.observedAt)
            .where(BID_NOTICE_RESULTS.ID.eq(resultId))
            .execute()
    }

    /**
     * 결과가 새로 생겼거나 이전 상태가 미공개이고, 저장 뒤 사용자가 볼 수 있는 상태가 됐을 때만 true다.
     * 이미 공개된 실행의 낙찰·유찰·재입찰 보강은 다시 알리지 않기 위해 false로 남긴다.
     */
    private fun isFirstPublicResult(
        inserted: Boolean,
        change: ResultStatusChange,
    ): Boolean = (inserted || change.before == RESULT_NOT_PUBLISHED) && change.after in PUBLIC_STATUSES

    private fun nextStatus(
        current: String,
        command: BidNoticeResultScalarProjectionCommand,
    ): String =
        when (command) {
            is BidNoticeResultScalarProjectionCommand.OpeningSummary -> openingTransition(current, openingStatus(command.progress))
            is BidNoticeResultScalarProjectionCommand.FinalAward -> terminalTransition(current, RESULT_AWARDED)
            is BidNoticeResultScalarProjectionCommand.Failing -> terminalTransition(current, RESULT_UNSUCCESSFUL)
            is BidNoticeResultScalarProjectionCommand.Rebid -> if (current in TERMINAL_STATUSES) current else RESULT_NOT_PUBLISHED
        }

    private fun openingTransition(
        current: String,
        incoming: String,
    ): String =
        when {
            incoming == RESULT_OPENED && current in TERMINAL_STATUSES -> current
            incoming in TERMINAL_STATUSES -> terminalTransition(current, incoming)
            else -> incoming
        }

    private fun terminalTransition(
        current: String,
        incoming: String,
    ): String =
        when {
            current !in TERMINAL_STATUSES -> incoming
            current == incoming -> current
            current == RESULT_UNSUCCESSFUL && incoming == RESULT_REBID -> RESULT_REBID
            else ->
                throw NaraSourcePayloadJobPermanentException(
                    "서로 다른 공식 BID_RESULT terminal 상태가 충돌합니다. current=$current, incoming=$incoming",
                )
        }

    private fun applyPreviousRebidStatus(
        command: BidNoticeResultScalarProjectionCommand.Rebid,
        currentStatus: String,
    ) {
        terminalTransition(currentStatus, RESULT_REBID)
        val changed =
            dsl
                .update(BID_NOTICE_RESULTS)
                .set(BID_NOTICE_RESULTS.RESULT_STATUS, RESULT_REBID)
                .set(BID_NOTICE_RESULTS.REBID_REASON, command.reason)
                .set(BID_NOTICE_RESULTS.REBID_DEADLINE_AT, command.bidCloseAt)
                .set(BID_NOTICE_RESULTS.REBID_OPEN_AT, command.openAt)
                .set(BID_NOTICE_RESULTS.UPDATED_AT, command.observedAt)
                .where(BID_NOTICE_RESULTS.ID.eq(command.previousBidResultId))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                .execute()
        if (changed != 1) persistenceError("재입찰 기존 결과 실행을 갱신할 수 없습니다.")
    }

    private fun applyNoRowsStatus(
        resultId: Long,
        command: BidNoticeResultScalarNoRowsCommand,
    ) {
        if (command.sourceOperation.semanticGroup != BidNoticeResultSemanticGroup.FINAL_AWARD) return
        dsl
            .update(BID_NOTICE_RESULTS)
            .set(BID_NOTICE_RESULTS.RESULT_STATUS, RESULT_AWARD_PENDING)
            .set(BID_NOTICE_RESULTS.UPDATED_AT, command.observedAt)
            .where(BID_NOTICE_RESULTS.ID.eq(resultId))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .and(BID_NOTICE_RESULTS.RESULT_STATUS.`in`(RESULT_OPENED, RESULT_AWARD_PENDING))
            .execute()
    }

    private fun lockResultStatus(resultId: Long): String =
        dsl
            .select(BID_NOTICE_RESULTS.RESULT_STATUS)
            .from(BID_NOTICE_RESULTS)
            .where(BID_NOTICE_RESULTS.ID.eq(resultId))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne(BID_NOTICE_RESULTS.RESULT_STATUS)
            ?: persistenceError("BID_RESULT 실행 상태를 잠글 수 없습니다.")

    private fun evidence(
        command: BidNoticeResultScalarProjectionCommand,
        observationStatus: String,
    ) = BidNoticeResultScalarSourceStateStore.Evidence(
        command.sourcePayloadId,
        command.targetId,
        command.sourceOperation.name,
        observationStatus,
        command.sourceVersionAt,
        command.contentFingerprint,
        command.observedAt,
        laterFetchWins = command is BidNoticeResultScalarProjectionCommand.OpeningSummary,
    )

    private fun evidence(
        command: BidNoticeResultScalarNoRowsCommand,
        observationStatus: String,
    ) = BidNoticeResultScalarSourceStateStore.Evidence(
        command.sourcePayloadId,
        command.targetId,
        command.sourceOperation.name,
        observationStatus,
        command.sourceVersionAt,
        command.contentFingerprint,
        command.observedAt,
    )

    private fun combine(
        current: BidNoticeResultProjectionApplyResult,
        next: BidNoticeResultProjectionApplyResult,
    ): BidNoticeResultProjectionApplyResult =
        when {
            current == BidNoticeResultProjectionApplyResult.APPLIED || next == BidNoticeResultProjectionApplyResult.APPLIED ->
                BidNoticeResultProjectionApplyResult.APPLIED
            current == BidNoticeResultProjectionApplyResult.SUPERSEDED || next == BidNoticeResultProjectionApplyResult.SUPERSEDED ->
                BidNoticeResultProjectionApplyResult.SUPERSEDED
            else -> next
        }

    private fun initialStatus(command: BidNoticeResultScalarProjectionCommand): String =
        when (command) {
            is BidNoticeResultScalarProjectionCommand.OpeningSummary -> openingStatus(command.progress)
            is BidNoticeResultScalarProjectionCommand.FinalAward -> RESULT_AWARDED
            is BidNoticeResultScalarProjectionCommand.Failing -> RESULT_UNSUCCESSFUL
            is BidNoticeResultScalarProjectionCommand.Rebid -> RESULT_NOT_PUBLISHED
        }

    private fun openingStatus(progress: NaraBidResultOpeningProgress): String =
        when (progress) {
            NaraBidResultOpeningProgress.OPENED -> RESULT_OPENED
            NaraBidResultOpeningProgress.FAILED -> RESULT_UNSUCCESSFUL
            NaraBidResultOpeningProgress.REBID -> RESULT_REBID
        }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val HAS_ROWS = "HAS_ROWS"
        const val NO_ROWS = "NO_ROWS"
        const val RESULT_NOT_PUBLISHED = "NOT_PUBLISHED"
        const val RESULT_OPENED = "OPENED"
        const val RESULT_AWARD_PENDING = "AWARD_PENDING"
        const val RESULT_AWARDED = "AWARDED"
        const val RESULT_UNSUCCESSFUL = "UNSUCCESSFUL"
        const val RESULT_REBID = "REBID"
        val TERMINAL_STATUSES = setOf(RESULT_AWARDED, RESULT_UNSUCCESSFUL, RESULT_REBID)
        val PUBLIC_STATUSES = setOf(RESULT_OPENED, RESULT_AWARDED, RESULT_UNSUCCESSFUL, RESULT_REBID)
    }

    private data class ResolvedResult(
        val id: Long,
        val inserted: Boolean,
    )

    private data class ResultStatusChange(
        val before: String,
        val after: String,
    )
}
