package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckLifecyclePort
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPolicy
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckSchedule
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.OffsetDateTime

/** 실제 적용 공고의 개찰시각과 취소 상태를 notice-level recheck state에 반영한다. */
@Repository
class BidNoticeResultRecheckLifecyclePersistenceAdapter(
    private val dsl: DSLContext,
    private val policy: BidNoticeResultRecheckPolicy,
    private val clock: Clock,
) : BidNoticeResultRecheckLifecyclePort {
    override fun synchronizeAppliedNotices(
        commands: List<BidNoticeUpsertCommand>,
        synchronizedAt: OffsetDateTime,
    ) {
        commands.sortedWith(compareBy({ it.bidNtceNo }, { it.bidNtceOrd })).forEach { command ->
            val noticeId = lockNoticeId(command)
            if (command.status == BidNoticeStatus.CANCELLED) {
                completeStates(noticeId, synchronizedAt)
            } else {
                command.openDate?.let { localOpenAt ->
                    synchronizeDiscovery(
                        noticeId = noticeId,
                        plannedOpenAt = localOpenAt.atZone(clock.zone).toOffsetDateTime(),
                        synchronizedAt = synchronizedAt,
                    )
                }
            }
        }
    }

    private fun lockNoticeId(command: BidNoticeUpsertCommand): Long =
        dsl
            .select(BID_NOTICES.ID)
            .from(BID_NOTICES)
            .where(BID_NOTICES.BID_NTCE_NO.eq(command.bidNtceNo))
            .and(BID_NOTICES.BID_NTCE_ORD.eq(command.bidNtceOrd))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne(BID_NOTICES.ID)
            ?: persistenceError("적용된 공고의 recheck lifecycle 대상을 찾을 수 없습니다. key=${command.key}")

    private fun synchronizeDiscovery(
        noticeId: Long,
        plannedOpenAt: OffsetDateTime,
        synchronizedAt: OffsetDateTime,
    ) {
        val existing =
            dsl
                .selectFrom(BID_NOTICE_RESULT_RECHECK_STATES)
                .where(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID.eq(noticeId))
                .and(BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID.isNull)
                .and(BID_NOTICE_RESULT_RECHECK_STATES.PHASE.eq(BidNoticeResultRecheckPhase.OPENING_RESULT.name))
                .and(BID_NOTICE_RESULT_RECHECK_STATES.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne()
        if (existing == null) {
            insertDiscovery(noticeId, plannedOpenAt, synchronizedAt)
            return
        }
        if (enumValue<BidNoticeResultRecheckStatus>(existing.recheckStatus, "recheck status") != BidNoticeResultRecheckStatus.ACTIVE) {
            return
        }
        if (countActiveResults(noticeId) > 0) return
        applySchedule(existing.id ?: persistenceError("recheck state ID가 없습니다."), plannedOpenAt, synchronizedAt)
    }

    private fun insertDiscovery(
        noticeId: Long,
        plannedOpenAt: OffsetDateTime,
        synchronizedAt: OffsetDateTime,
    ) {
        val schedule = policy.initialOpeningSchedule(plannedOpenAt, synchronizedAt)
        val insert =
            dsl
                .insertInto(BID_NOTICE_RESULT_RECHECK_STATES)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID, noticeId)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.PHASE, BidNoticeResultRecheckPhase.OPENING_RESULT.name)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.BASE_OPEN_AT, plannedOpenAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.CREATED_AT, synchronizedAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, synchronizedAt)
        when (schedule) {
            is BidNoticeResultRecheckSchedule.Active ->
                insert
                    .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.ACTIVE.name)
                    .set(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT, schedule.nextCheckAt)

            BidNoticeResultRecheckSchedule.Exhausted ->
                insert
                    .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.EXHAUSTED.name)
                    .set(BID_NOTICE_RESULT_RECHECK_STATES.EXHAUSTED_AT, synchronizedAt)
        }
        if (insert.onConflictDoNothing().execute() !in 0..1) persistenceError("notice-level recheck state 저장 건수가 올바르지 않습니다.")
    }

    private fun applySchedule(
        stateId: Long,
        plannedOpenAt: OffsetDateTime,
        synchronizedAt: OffsetDateTime,
    ) {
        val schedule = policy.initialOpeningSchedule(plannedOpenAt, synchronizedAt)
        val affected =
            when (schedule) {
                is BidNoticeResultRecheckSchedule.Active ->
                    dsl
                        .update(BID_NOTICE_RESULT_RECHECK_STATES)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.BASE_OPEN_AT, plannedOpenAt)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, synchronizedAt)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT, schedule.nextCheckAt)
                        .where(BID_NOTICE_RESULT_RECHECK_STATES.ID.eq(stateId))
                        .and(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS.eq(BidNoticeResultRecheckStatus.ACTIVE.name))
                        .execute()

                BidNoticeResultRecheckSchedule.Exhausted ->
                    dsl
                        .update(BID_NOTICE_RESULT_RECHECK_STATES)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.BASE_OPEN_AT, plannedOpenAt)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, synchronizedAt)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.EXHAUSTED.name)
                        .setNull(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT)
                        .set(BID_NOTICE_RESULT_RECHECK_STATES.EXHAUSTED_AT, synchronizedAt)
                        .where(BID_NOTICE_RESULT_RECHECK_STATES.ID.eq(stateId))
                        .and(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS.eq(BidNoticeResultRecheckStatus.ACTIVE.name))
                        .execute()
            }
        if (affected != 1) persistenceError("notice-level recheck state 갱신 건수가 올바르지 않습니다.")
    }

    private fun completeStates(
        noticeId: Long,
        completedAt: OffsetDateTime,
    ) {
        dsl
            .update(BID_NOTICE_RESULT_RECHECK_STATES)
            .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.COMPLETED.name)
            .setNull(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT)
            .setNull(BID_NOTICE_RESULT_RECHECK_STATES.EXHAUSTED_AT)
            .set(BID_NOTICE_RESULT_RECHECK_STATES.COMPLETED_AT, completedAt)
            .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, completedAt)
            .where(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID.eq(noticeId))
            .and(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS.ne(BidNoticeResultRecheckStatus.COMPLETED.name))
            .and(BID_NOTICE_RESULT_RECHECK_STATES.DELETED_AT.isNull)
            .execute()
    }

    private fun countActiveResults(noticeId: Long): Int =
        dsl.fetchCount(
            dsl
                .selectOne()
                .from(BID_NOTICE_RESULTS)
                .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(noticeId))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull),
        )

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        label: String,
    ): T =
        try {
            enumValueOf(value ?: persistenceError("$label 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("지원하지 않는 $label 값입니다. value=$value")
        }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
