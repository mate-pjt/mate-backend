package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDueGroup
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDueState
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record1
import org.jooq.Select
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/**
 * due 공고를 결정적 순서로 훑고 기능 전용 advisory lock 아래 state 집합을 확정한다.
 *
 * 개찰 확인이 훨씬 많아 오래된 순서로만 고르면 최종 낙찰 확인이 몇 주씩 밀린다.
 * 그래서 전체 수는 그대로 두고 1/4을 최종 낙찰에 먼저 준다. 낙찰이 그보다 적으면 남은 자리는 나머지가 쓴다.
 */
@Component
class BidNoticeResultRecheckDueSelector(
    private val dsl: DSLContext,
) {
    fun lockAndFind(
        currentAt: OffsetDateTime,
        limit: Int,
    ): List<BidNoticeResultDueGroup> {
        completeUnreservedUnavailableNotices(currentAt)
        val awardLimit = limit / AWARD_SHARE
        // 후보를 읽은 뒤 다른 작업이 최종 낙찰 확인을 미뤘을 수 있어, 잠근 뒤에도 남아 있는 공고만 배정에 센다.
        val awardGroups =
            lockGroups(candidateNoticeIds(currentAt, awardLimit, finalAwardState()), currentAt, awardLimit, ::hasFinalAwardState)
        val awardNoticeIds = awardGroups.map(BidNoticeResultDueGroup::bidNoticeId).toSet()
        val otherGroups =
            lockGroups(
                candidateNoticeIds(currentAt, limit, DSL.noCondition()).filterNot(awardNoticeIds::contains),
                currentAt,
                limit - awardGroups.size,
            )
        return (awardGroups + otherGroups).sortedWith(
            compareBy(BidNoticeResultDueGroup::selectedNextCheckAt, BidNoticeResultDueGroup::bidNoticeId),
        )
    }

    private fun lockGroups(
        candidateIds: List<Long>,
        currentAt: OffsetDateTime,
        limit: Int,
        accepts: (BidNoticeResultDueGroup) -> Boolean = { true },
    ): List<BidNoticeResultDueGroup> {
        val selected = mutableListOf<BidNoticeResultDueGroup>()
        for (bidNoticeId in candidateIds) {
            if (selected.size == limit) break
            if (!tryLockNotice(bidNoticeId)) continue
            lockAndBuildGroup(bidNoticeId, currentAt)?.takeIf(accepts)?.let(selected::add)
        }
        return selected
    }

    /** 예약되지 않은 삭제·취소 공고 state를 후보 조회 시점에 종결해 ACTIVE 누적을 막는다. */
    private fun completeUnreservedUnavailableNotices(completedAt: OffsetDateTime) {
        dsl
            .update(BID_NOTICE_RESULT_RECHECK_STATES)
            .set(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS, BidNoticeResultRecheckStatus.COMPLETED.name)
            .setNull(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT)
            .set(BID_NOTICE_RESULT_RECHECK_STATES.COMPLETED_AT, completedAt)
            .set(BID_NOTICE_RESULT_RECHECK_STATES.UPDATED_AT, completedAt)
            .where(activeState())
            .and(noActiveReservationForState())
            .and(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID.`in`(unavailableNoticeIds()))
            .execute()
    }

    /** 삭제되거나 취소된 공고다. `idx_bid_notices_unavailable`의 조건과 같아야 공고 표 전체를 읽지 않는다. */
    internal fun unavailableNoticeIds(): Select<Record1<Long?>> =
        dsl
            .select(BID_NOTICES.ID)
            .from(BID_NOTICES)
            .where(BID_NOTICES.DELETED_AT.isNotNull.or(BID_NOTICES.STATUS.eq(DSL.inline(BidNoticeStatus.CANCELLED.name))))

    private fun candidateNoticeIds(
        currentAt: OffsetDateTime,
        limit: Int,
        stateCondition: Condition,
    ): List<Long> {
        val earliestNextCheckAt = DSL.min(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT)
        return dsl
            .select(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID, earliestNextCheckAt)
            .from(BID_NOTICE_RESULT_RECHECK_STATES)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID))
            .where(BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS.eq(ACTIVE))
            .and(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT.le(currentAt))
            .and(BID_NOTICE_RESULT_RECHECK_STATES.DELETED_AT.isNull)
            .and(stateCondition)
            .and(BID_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICES.STATUS.ne(BidNoticeStatus.CANCELLED.name))
            .and(noActiveReservationForNotice())
            .groupBy(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID)
            .orderBy(earliestNextCheckAt, BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID)
            .limit(candidateScanLimit(limit))
            .fetch(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID)
            .filterNotNull()
    }

    private fun lockAndBuildGroup(
        bidNoticeId: Long,
        currentAt: OffsetDateTime,
    ): BidNoticeResultDueGroup? {
        if (hasActiveReservation(bidNoticeId)) return null
        val notice = lockNotice(bidNoticeId) ?: return null
        val resultIds = lockActiveResultIds(bidNoticeId)
        val states = lockDueStates(bidNoticeId, currentAt)
        if (states.isEmpty()) return null
        val targetPhase =
            if (states.any { it.phase == BidNoticeResultRecheckPhase.OPENING_RESULT }) {
                BidNoticeResultRecheckPhase.OPENING_RESULT
            } else {
                BidNoticeResultRecheckPhase.FINAL_AWARD
            }
        return BidNoticeResultDueGroup(
            bidNoticeId = bidNoticeId,
            bidNoticeNo = required(notice[BID_NOTICES.BID_NTCE_NO], "공고번호가 없습니다."),
            bidNoticeOrder = required(notice[BID_NOTICES.BID_NTCE_ORD], "공고차수가 없습니다."),
            businessType = enumValue(notice[BID_NOTICES.BID_TYPE], "공고 업무 유형"),
            phase = targetPhase,
            selectedNextCheckAt = states.minOf(BidNoticeResultDueState::nextCheckAt),
            selectedBaseOpenAt = states.mapNotNull(BidNoticeResultDueState::baseOpenAt).minOrNull(),
            states = states,
            activeBidResultIds = resultIds,
        )
    }

    private fun lockNotice(bidNoticeId: Long) =
        dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD, BID_NOTICES.BID_TYPE)
            .from(BID_NOTICES)
            .where(BID_NOTICES.ID.eq(bidNoticeId))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICES.STATUS.ne(BidNoticeStatus.CANCELLED.name))
            .forUpdate()
            .fetchOne()

    private fun lockActiveResultIds(bidNoticeId: Long): List<Long> =
        dsl
            .select(BID_NOTICE_RESULTS.ID)
            .from(BID_NOTICE_RESULTS)
            .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(bidNoticeId))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_RESULTS.ID)
            .forUpdate()
            .fetch(BID_NOTICE_RESULTS.ID)
            .filterNotNull()

    private fun lockDueStates(
        bidNoticeId: Long,
        currentAt: OffsetDateTime,
    ): List<BidNoticeResultDueState> =
        dueStates(bidNoticeId, currentAt)
            .forUpdate()
            .fetch { state ->
                BidNoticeResultDueState(
                    id = required(state.id, "recheck state ID가 없습니다."),
                    phase = enumValue(state.phase, "recheck state phase"),
                    nextCheckAt = required(state.nextCheckAt, "ACTIVE recheck state의 nextCheckAt이 없습니다."),
                    baseOpenAt = state.baseOpenAt,
                )
            }

    /** 한 공고에서 확인할 때가 된 기록이다. 공고마다 부르므로 `idx_bn_result_recheck_active_notice`로 그 공고의 기록만 읽어야 한다. */
    internal fun dueStates(
        bidNoticeId: Long,
        currentAt: OffsetDateTime,
    ) = dsl
        .selectFrom(BID_NOTICE_RESULT_RECHECK_STATES)
        .where(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID.eq(bidNoticeId))
        .and(activeState())
        .and(BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT.le(currentAt))
        .and(noActiveReservationForState())
        .orderBy(BID_NOTICE_RESULT_RECHECK_STATES.ID)

    /** 상태를 고정값으로 넣어 부분 인덱스를 항상 쓸 수 있게 한다. */
    private fun activeState(): Condition =
        BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS
            .eq(DSL.inline(ACTIVE))
            .and(BID_NOTICE_RESULT_RECHECK_STATES.DELETED_AT.isNull)

    private fun finalAwardState(): Condition = BID_NOTICE_RESULT_RECHECK_STATES.PHASE.eq(FINAL_AWARD)

    private fun hasFinalAwardState(group: BidNoticeResultDueGroup): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(BID_NOTICE_RESULT_RECHECK_STATES)
                .where(BID_NOTICE_RESULT_RECHECK_STATES.ID.`in`(group.states.map(BidNoticeResultDueState::id)))
                .and(finalAwardState()),
        )

    private fun noActiveReservationForNotice() =
        DSL.notExists(
            DSL
                .selectOne()
                .from(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS)
                .where(
                    BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.BID_NOTICE_ID
                        .eq(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID),
                ).and(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RELEASED_AT.isNull),
        )

    private fun noActiveReservationForState() =
        DSL.notExists(
            DSL
                .selectOne()
                .from(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS)
                .where(
                    BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RECHECK_STATE_ID
                        .eq(BID_NOTICE_RESULT_RECHECK_STATES.ID),
                ).and(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RELEASED_AT.isNull),
        )

    /** advisory lock 획득 뒤 후보 조회 이후 생긴 공고 단위 reservation을 다시 검산한다. */
    private fun hasActiveReservation(bidNoticeId: Long): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS)
                .where(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.BID_NOTICE_ID.eq(bidNoticeId))
                .and(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RELEASED_AT.isNull),
        )

    private fun tryLockNotice(bidNoticeId: Long): Boolean {
        val lockKey = "$NOTICE_LOCK_NAMESPACE:$bidNoticeId"
        return dsl
            .fetch(
                "SELECT pg_try_advisory_xact_lock(hashtextextended(?, ?)) AS locked",
                lockKey,
                NOTICE_LOCK_SEED,
            ).get(0)
            .get("locked", Boolean::class.java) == true
    }

    private fun candidateScanLimit(limit: Int): Int = (limit * CANDIDATE_SCAN_MULTIPLIER).coerceAtMost(MAX_CANDIDATE_SCAN)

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

    private companion object {
        const val ACTIVE = "ACTIVE"
        const val FINAL_AWARD = "FINAL_AWARD"
        const val AWARD_SHARE = 4
        const val NOTICE_LOCK_NAMESPACE = "bid-result-recheck-notice"
        const val NOTICE_LOCK_SEED = 0x42525253L
        const val CANDIDATE_SCAN_MULTIPLIER = 10
        const val MAX_CANDIDATE_SCAN = 1000
    }
}
