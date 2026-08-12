package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPolicy
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckSchedule
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** BID_RESULT result별 recheck state 생성과 고정 slot 전이를 담당한다. */
@Component
class BidNoticeResultRecheckStateStore(
    private val dsl: DSLContext,
    private val recheckPolicy: BidNoticeResultRecheckPolicy,
) {
    fun ensureResultStates(
        noticeIds: List<Long>,
        currentAt: OffsetDateTime,
    ) {
        if (noticeIds.isEmpty()) return
        val resultRows =
            dsl
                .select(
                    BID_NOTICE_RESULTS.ID,
                    BID_NOTICE_RESULTS.BID_NOTICE_ID,
                    BID_NOTICE_RESULTS.RESULT_STATUS,
                    BID_NOTICE_RESULTS.PLANNED_OPEN_AT,
                    BID_NOTICE_RESULTS.ACTUAL_OPEN_AT,
                ).from(BID_NOTICE_RESULTS)
                .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.`in`(noticeIds.distinct()))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                .orderBy(BID_NOTICE_RESULTS.BID_NOTICE_ID, BID_NOTICE_RESULTS.ID)
                .fetch()
        val resultIds = resultRows.map { required(it[BID_NOTICE_RESULTS.ID], "result ID가 없습니다.") }
        val existingStates = findExistingResultStates(resultIds)
        resultRows.forEach { row ->
            val resultId = required(row[BID_NOTICE_RESULTS.ID], "result ID가 없습니다.")
            val noticeId = required(row[BID_NOTICE_RESULTS.BID_NOTICE_ID], "result 공고 ID가 없습니다.")
            when (enumValue<BidNoticeResultStatus>(row[BID_NOTICE_RESULTS.RESULT_STATUS], "result status")) {
                BidNoticeResultStatus.NOT_PUBLISHED ->
                    ensureState(
                        noticeId,
                        resultId,
                        BidNoticeResultRecheckPhase.OPENING_RESULT,
                        required(row[BID_NOTICE_RESULTS.PLANNED_OPEN_AT], "미공개 결과의 plannedOpenAt이 없습니다."),
                        currentAt,
                        completed = false,
                        existingStates = existingStates,
                    )

                BidNoticeResultStatus.OPENED,
                BidNoticeResultStatus.AWARD_PENDING,
                -> {
                    ensureState(
                        noticeId,
                        resultId,
                        BidNoticeResultRecheckPhase.OPENING_RESULT,
                        row[BID_NOTICE_RESULTS.ACTUAL_OPEN_AT],
                        currentAt,
                        completed = true,
                        existingStates = existingStates,
                    )
                    ensureState(
                        noticeId,
                        resultId,
                        BidNoticeResultRecheckPhase.FINAL_AWARD,
                        required(row[BID_NOTICE_RESULTS.ACTUAL_OPEN_AT], "낙찰 대기 결과의 actualOpenAt이 없습니다."),
                        currentAt,
                        completed = false,
                        existingStates = existingStates,
                    )
                }

                BidNoticeResultStatus.AWARDED -> {
                    ensureState(
                        noticeId,
                        resultId,
                        BidNoticeResultRecheckPhase.OPENING_RESULT,
                        row[BID_NOTICE_RESULTS.ACTUAL_OPEN_AT],
                        currentAt,
                        true,
                        existingStates,
                    )
                    ensureState(
                        noticeId,
                        resultId,
                        BidNoticeResultRecheckPhase.FINAL_AWARD,
                        row[BID_NOTICE_RESULTS.ACTUAL_OPEN_AT],
                        currentAt,
                        true,
                        existingStates,
                    )
                }

                BidNoticeResultStatus.UNSUCCESSFUL,
                BidNoticeResultStatus.REBID,
                ->
                    ensureState(
                        noticeId,
                        resultId,
                        BidNoticeResultRecheckPhase.OPENING_RESULT,
                        row[BID_NOTICE_RESULTS.ACTUAL_OPEN_AT],
                        currentAt,
                        completed = true,
                        existingStates = existingStates,
                    )
            }
        }
    }

    fun findStates(stateIds: List<Long>): Map<Long, BidNoticeResultCompletionRecheckState> {
        val requestedIds = stateIds.distinct().sorted()
        if (requestedIds.isEmpty()) return emptyMap()
        val states =
            dsl
                .select(
                    BID_NOTICE_RESULT_RECHECK_STATES.ID,
                    BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID,
                    BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID,
                    BID_NOTICE_RESULT_RECHECK_STATES.PHASE,
                    BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS,
                    BID_NOTICE_RESULT_RECHECK_STATES.BASE_OPEN_AT,
                    BID_NOTICE_RESULTS.RESULT_STATUS,
                ).from(BID_NOTICE_RESULT_RECHECK_STATES)
                .leftJoin(BID_NOTICE_RESULTS)
                .on(BID_NOTICE_RESULTS.ID.eq(BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID))
                .where(BID_NOTICE_RESULT_RECHECK_STATES.ID.`in`(requestedIds))
                .orderBy(BID_NOTICE_RESULT_RECHECK_STATES.ID)
                .fetch { row ->
                    BidNoticeResultCompletionRecheckState(
                        id = required(row[BID_NOTICE_RESULT_RECHECK_STATES.ID], "state ID가 없습니다."),
                        bidNoticeId = required(row[BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID], "state notice ID가 없습니다."),
                        bidResultId = row[BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID],
                        phase = enumValue(row[BID_NOTICE_RESULT_RECHECK_STATES.PHASE], "recheck phase"),
                        status = enumValue(row[BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS], "recheck status"),
                        baseOpenAt = row[BID_NOTICE_RESULT_RECHECK_STATES.BASE_OPEN_AT],
                        resultStatus = row[BID_NOTICE_RESULTS.RESULT_STATUS]?.let { enumValue<BidNoticeResultStatus>(it, "result status") },
                    )
                }.associateBy(BidNoticeResultCompletionRecheckState::id)
        if (states.size != requestedIds.size) persistenceError("recheck state 일괄 조회 건수가 올바르지 않습니다.")
        return states
    }

    fun findNotices(noticeIds: List<Long>): Map<Long, BidNoticeResultCompletionNotice> {
        val requestedIds = noticeIds.distinct().sorted()
        if (requestedIds.isEmpty()) return emptyMap()
        val notices =
            dsl
                .select(BID_NOTICES.ID, BID_NOTICES.STATUS, BID_NOTICES.DELETED_AT)
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.`in`(requestedIds))
                .orderBy(BID_NOTICES.ID)
                .fetch { row ->
                    val noticeId = required(row[BID_NOTICES.ID], "recheck notice ID가 없습니다.")
                    val status = enumValue<BidNoticeStatus>(row[BID_NOTICES.STATUS], "공고 상태")
                    noticeId to BidNoticeResultCompletionNotice(row[BID_NOTICES.DELETED_AT] != null || status == BidNoticeStatus.CANCELLED)
                }.toMap()
        if (notices.size != requestedIds.size) persistenceError("recheck notice 일괄 조회 건수가 올바르지 않습니다.")
        return notices
    }

    fun advance(
        state: BidNoticeResultCompletionRecheckState,
        currentAt: OffsetDateTime,
    ) {
        if (state.status != BidNoticeResultRecheckStatus.ACTIVE) return
        val base = state.baseOpenAt ?: persistenceError("ACTIVE recheck state의 기준 개찰시각이 없습니다. stateId=${state.id}")
        when (val schedule = schedule(state.phase, base, currentAt, initial = false)) {
            is BidNoticeResultRecheckSchedule.Active -> {
                val affected =
                    dsl
                        .update(BID_NOTICE_RESULT_RECHECK_STATES)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT, schedule.nextCheckAt)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.LAST_CHECKED_AT, currentAt)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, currentAt)
                        .where(BID_NOTICE_RESULT_RECHECK_STATES.ID.eq(state.id))
                        .and(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS.eq(BidNoticeResultRecheckStatus.ACTIVE.name))
                        .execute()
                if (affected != 1) persistenceError("recheck state 다음 slot 갱신 건수가 올바르지 않습니다.")
            }

            BidNoticeResultRecheckSchedule.Exhausted -> exhaust(state.id, currentAt)
        }
    }

    /** 예약이 없던 상세 기술 실패도 현재 상태에서 다음 고정 slot로 전진시킨다. */
    fun rescheduleAfterTechnicalFailure(
        resultId: Long,
        phase: BidNoticeResultRecheckPhase,
        currentAt: OffsetDateTime,
    ) {
        val row =
            dsl
                .select(
                    BID_NOTICE_RESULT_RECHECK_STATES.ID,
                    BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS,
                    BID_NOTICE_RESULT_RECHECK_STATES.BASE_OPEN_AT,
                ).from(BID_NOTICE_RESULT_RECHECK_STATES)
                .where(BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID.eq(resultId))
                .and(BID_NOTICE_RESULT_RECHECK_STATES.PHASE.eq(phase.name))
                .and(BID_NOTICE_RESULT_RECHECK_STATES.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne()
                ?: persistenceError("기술 실패 result recheck state를 찾을 수 없습니다. resultId=$resultId, phase=$phase")
        val status = enumValue<BidNoticeResultRecheckStatus>(row[BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS], "recheck status")
        if (status == BidNoticeResultRecheckStatus.EXHAUSTED) return
        val stateId = required(row[BID_NOTICE_RESULT_RECHECK_STATES.ID], "기술 실패 recheck state ID가 없습니다.")
        val base = required(row[BID_NOTICE_RESULT_RECHECK_STATES.BASE_OPEN_AT], "기술 실패 recheck state의 기준 개찰시각이 없습니다.")
        when (val schedule = schedule(phase, base, currentAt, initial = false)) {
            is BidNoticeResultRecheckSchedule.Active ->
                when (status) {
                    BidNoticeResultRecheckStatus.ACTIVE -> advanceActive(stateId, schedule.nextCheckAt, currentAt)
                    BidNoticeResultRecheckStatus.COMPLETED -> reactivate(stateId, schedule.nextCheckAt, currentAt)
                    BidNoticeResultRecheckStatus.EXHAUSTED -> Unit
                }

            BidNoticeResultRecheckSchedule.Exhausted ->
                when (status) {
                    BidNoticeResultRecheckStatus.ACTIVE -> exhaust(stateId, currentAt)
                    BidNoticeResultRecheckStatus.COMPLETED -> exhaustCompleted(stateId, currentAt)
                    BidNoticeResultRecheckStatus.EXHAUSTED -> Unit
                }
        }
    }

    fun complete(
        state: BidNoticeResultCompletionRecheckState,
        completedAt: OffsetDateTime,
    ) {
        if (state.status == BidNoticeResultRecheckStatus.COMPLETED) return
        val affected =
            dsl
                .update(BID_NOTICE_RESULT_RECHECK_STATES)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.COMPLETED.name)
                .setNull(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT)
                .setNull(BID_NOTICE_RESULT_RECHECK_STATES.EXHAUSTED_AT)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.LAST_CHECKED_AT, completedAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.COMPLETED_AT, completedAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, completedAt)
                .where(BID_NOTICE_RESULT_RECHECK_STATES.ID.eq(state.id))
                .execute()
        if (affected != 1) persistenceError("recheck state 완료 건수가 올바르지 않습니다.")
    }

    private fun ensureState(
        noticeId: Long,
        resultId: Long,
        phase: BidNoticeResultRecheckPhase,
        baseOpenAt: OffsetDateTime?,
        currentAt: OffsetDateTime,
        completed: Boolean,
        existingStates: Set<Pair<Long, BidNoticeResultRecheckPhase>>,
    ) {
        if (resultId to phase in existingStates) return
        val insert =
            dsl
                .insertInto(BID_NOTICE_RESULT_RECHECK_STATES)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID, noticeId)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID, resultId)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.PHASE, phase.name)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.BASE_OPEN_AT, baseOpenAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.CREATED_AT, currentAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, currentAt)
        if (completed) {
            insert
                .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.COMPLETED.name)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.COMPLETED_AT, currentAt)
        } else {
            val base = baseOpenAt ?: persistenceError("ACTIVE recheck state의 기준 개찰시각이 없습니다.")
            when (val schedule = schedule(phase, base, currentAt, initial = true)) {
                is BidNoticeResultRecheckSchedule.Active ->
                    insert
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.ACTIVE.name)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT, schedule.nextCheckAt)

                BidNoticeResultRecheckSchedule.Exhausted ->
                    insert
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.EXHAUSTED.name)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.EXHAUSTED_AT, currentAt)
            }
        }
        if (insert.onConflictDoNothing().execute() !in 0..1) persistenceError("result recheck state 저장 건수가 올바르지 않습니다.")
    }

    private fun findExistingResultStates(resultIds: List<Long>): Set<Pair<Long, BidNoticeResultRecheckPhase>> {
        if (resultIds.isEmpty()) return emptySet()
        return dsl
            .select(BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID, BID_NOTICE_RESULT_RECHECK_STATES.PHASE)
            .from(BID_NOTICE_RESULT_RECHECK_STATES)
            .where(BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID.`in`(resultIds))
            .and(BID_NOTICE_RESULT_RECHECK_STATES.DELETED_AT.isNull)
            .fetch { row ->
                required(row[BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID], "기존 result recheck state의 result ID가 없습니다.") to
                    enumValue<BidNoticeResultRecheckPhase>(
                        row[BID_NOTICE_RESULT_RECHECK_STATES.PHASE],
                        "기존 result recheck phase",
                    )
            }.toSet()
    }

    private fun schedule(
        phase: BidNoticeResultRecheckPhase,
        base: OffsetDateTime,
        currentAt: OffsetDateTime,
        initial: Boolean,
    ): BidNoticeResultRecheckSchedule =
        when (phase) {
            BidNoticeResultRecheckPhase.OPENING_RESULT ->
                if (initial) recheckPolicy.initialOpeningSchedule(base, currentAt) else recheckPolicy.nextOpeningSchedule(base, currentAt)
            BidNoticeResultRecheckPhase.FINAL_AWARD -> recheckPolicy.nextAwardSchedule(base, currentAt)
        }

    private fun reactivate(
        stateId: Long,
        nextCheckAt: OffsetDateTime,
        updatedAt: OffsetDateTime,
    ) {
        val affected =
            dsl
                .update(BID_NOTICE_RESULT_RECHECK_STATES)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.ACTIVE.name)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT, nextCheckAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.LAST_CHECKED_AT, updatedAt)
                .setNull(BID_NOTICE_RESULT_RECHECK_STATES.EXHAUSTED_AT)
                .setNull(BID_NOTICE_RESULT_RECHECK_STATES.COMPLETED_AT)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, updatedAt)
                .where(BID_NOTICE_RESULT_RECHECK_STATES.ID.eq(stateId))
                .and(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS.eq(BidNoticeResultRecheckStatus.COMPLETED.name))
                .execute()
        if (affected != 1) persistenceError("기술 실패 recheck state 재활성화 건수가 올바르지 않습니다.")
    }

    private fun advanceActive(
        stateId: Long,
        nextCheckAt: OffsetDateTime,
        updatedAt: OffsetDateTime,
    ) {
        val affected =
            dsl
                .update(BID_NOTICE_RESULT_RECHECK_STATES)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT, nextCheckAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.LAST_CHECKED_AT, updatedAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, updatedAt)
                .where(BID_NOTICE_RESULT_RECHECK_STATES.ID.eq(stateId))
                .and(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS.eq(BidNoticeResultRecheckStatus.ACTIVE.name))
                .execute()
        if (affected != 1) persistenceError("기술 실패 recheck state 다음 slot 갱신 건수가 올바르지 않습니다.")
    }

    private fun exhaustCompleted(
        stateId: Long,
        exhaustedAt: OffsetDateTime,
    ) {
        val affected =
            dsl
                .update(BID_NOTICE_RESULT_RECHECK_STATES)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.EXHAUSTED.name)
                .setNull(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.LAST_CHECKED_AT, exhaustedAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.EXHAUSTED_AT, exhaustedAt)
                .setNull(BID_NOTICE_RESULT_RECHECK_STATES.COMPLETED_AT)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, exhaustedAt)
                .where(BID_NOTICE_RESULT_RECHECK_STATES.ID.eq(stateId))
                .and(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS.eq(BidNoticeResultRecheckStatus.COMPLETED.name))
                .execute()
        if (affected != 1) persistenceError("기술 실패 recheck state 소진 건수가 올바르지 않습니다.")
    }

    private fun exhaust(
        stateId: Long,
        exhaustedAt: OffsetDateTime,
    ) {
        val affected =
            dsl
                .update(BID_NOTICE_RESULT_RECHECK_STATES)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.EXHAUSTED.name)
                .setNull(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.LAST_CHECKED_AT, exhaustedAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.EXHAUSTED_AT, exhaustedAt)
                .setNull(BID_NOTICE_RESULT_RECHECK_STATES.COMPLETED_AT)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, exhaustedAt)
                .where(BID_NOTICE_RESULT_RECHECK_STATES.ID.eq(stateId))
                .and(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS.eq(BidNoticeResultRecheckStatus.ACTIVE.name))
                .execute()
        if (affected != 1) persistenceError("recheck state 소진 건수가 올바르지 않습니다.")
    }

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        label: String,
    ): T =
        try {
            enumValueOf(required(value, "$label 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("지원하지 않는 $label 값입니다. value=$value")
        }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

data class BidNoticeResultCompletionRecheckState(
    val id: Long,
    val bidNoticeId: Long,
    val bidResultId: Long?,
    val phase: BidNoticeResultRecheckPhase,
    val status: BidNoticeResultRecheckStatus,
    val baseOpenAt: OffsetDateTime?,
    val resultStatus: BidNoticeResultStatus?,
)

data class BidNoticeResultCompletionNotice(
    val unavailable: Boolean,
)
