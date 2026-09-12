package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRecoveryPort
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchRecord
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeOperationalClosureReason
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** 원문을 읽지 않는 bounded SQL이다. 모든 변경은 호출자의 group→target/attempt 잠금에 참여한다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class NaraRangeRecoveryPersistenceAdapter(
    private val dsl: DSLContext,
) : NaraRangeRecoveryPort {
    override fun expiryCandidates(
        now: Instant,
        limit: Int,
    ): List<Long> {
        require(limit in 1..100)
        return dsl
            .fetch(
                """
                SELECT t.id FROM nara_range_collection_targets t
                LEFT JOIN nara_range_collection_attempts a ON a.id=t.current_attempt_id
                LEFT JOIN nara_range_attempt_dispatches d ON d.attempt_id=a.id
                WHERE t.status IN ('QUEUED','RUNNING','RETRY_WAIT') AND
                 ((t.status <> 'RUNNING' AND t.queue_deadline_at <= CAST(? AS TIMESTAMPTZ))
                  OR (a.status='CLAIMED' AND t.status='RUNNING' AND
                    (a.current_lease_expires_at<=CAST(? AS TIMESTAMPTZ) OR a.processing_deadline_at<=CAST(? AS TIMESTAMPTZ)))
                  OR (a.status='PREPARED' AND d.state IN ('READY','RECONCILING')
                    AND d.submission_deadline_at<=CAST(? AS TIMESTAMPTZ)))
                ORDER BY t.queue_deadline_at,t.id LIMIT ?
                """.trimIndent(),
                now.atOffset(ZoneOffset.UTC),
                now.atOffset(ZoneOffset.UTC),
                now.atOffset(ZoneOffset.UTC),
                now.atOffset(ZoneOffset.UTC),
                limit,
            ).map { it.get("id", Long::class.java)!! }
    }

    override fun dueCandidates(
        now: Instant,
        limit: Int,
    ): List<Long> {
        require(limit in 1..100)
        return dsl
            .fetch(
                """
                SELECT t.id FROM nara_range_collection_targets t
                LEFT JOIN nara_range_collection_attempts a ON a.id=t.current_attempt_id
                LEFT JOIN nara_range_attempt_dispatches d ON d.attempt_id=a.id
                WHERE (t.status='QUEUED' AND (d.attempt_id IS NULL OR
                    (d.state IN ('READY','RECONCILING') AND d.next_action_at<=CAST(? AS TIMESTAMPTZ)
                      AND (d.token_expires_at IS NULL OR d.token_expires_at<=CAST(? AS TIMESTAMPTZ)))))
                  OR (t.status='RETRY_WAIT' AND NOT EXISTS
                    (SELECT 1 FROM nara_range_attempt_terminal_groups g
                     WHERE g.attempt_id=a.id AND g.next_eligible_at>CAST(? AS TIMESTAMPTZ)))
                ORDER BY COALESCE(d.next_action_at,t.queue_deadline_at),t.id LIMIT ?
                """.trimIndent(),
                now.atOffset(ZoneOffset.UTC),
                now.atOffset(ZoneOffset.UTC),
                now.atOffset(ZoneOffset.UTC),
                limit,
            ).map { it.get("id", Long::class.java)!! }
    }

    override fun ensureDispatch(
        binding: NaraRangeAttemptBinding,
        now: Instant,
    ) {
        dsl.execute(
            """
            INSERT INTO nara_range_attempt_dispatches(attempt_id,state,next_action_at)
            VALUES (?,'READY',CAST(? AS TIMESTAMPTZ)) ON CONFLICT DO NOTHING
            """.trimIndent(),
            binding.attemptId,
            now.atOffset(ZoneOffset.UTC),
        )
    }

    override fun findDispatch(attemptId: Long): NaraRangeDispatchRecord? {
        val row = dsl.fetchOne("SELECT * FROM nara_range_attempt_dispatches WHERE attempt_id=?", attemptId) ?: return null
        return try {
            NaraRangeDispatchRecord(
                attemptId,
                NaraRangeDispatchState.valueOf(row.get("state", String::class.java)!!),
                row.get("post_count", Int::class.java)!!,
                row.get("get_count", Int::class.java)!!,
                row.get("submission_deadline_at", OffsetDateTime::class.java)?.toInstant(),
                row.get("next_action_at", OffsetDateTime::class.java)!!.toInstant(),
                row.get("token", UUID::class.java),
                row.get("token_expires_at", OffsetDateTime::class.java)?.toInstant(),
                row.get("action", String::class.java)?.let(NaraRangeDispatchAction::valueOf),
            )
        } catch (_: IllegalArgumentException) {
            invalid()
        }
    }

    override fun saveDispatch(
        expected: NaraRangeDispatchRecord,
        updated: NaraRangeDispatchRecord,
    ) {
        if (expected.attemptId != updated.attemptId || findDispatch(expected.attemptId) != expected) invalid()
        if (dsl.execute(
                """
                UPDATE nara_range_attempt_dispatches SET state=?,post_count=?,get_count=?,submission_deadline_at=CAST(? AS TIMESTAMPTZ),
                    next_action_at=CAST(? AS TIMESTAMPTZ),token=CAST(? AS UUID),token_expires_at=CAST(? AS TIMESTAMPTZ),
                    action=? WHERE attempt_id=?
                """.trimIndent(),
                updated.state.name,
                updated.postCount,
                updated.getCount,
                updated.submissionDeadlineAt?.atOffset(ZoneOffset.UTC),
                updated.nextActionAt.atOffset(ZoneOffset.UTC),
                updated.token,
                updated.tokenExpiresAt?.atOffset(ZoneOffset.UTC),
                updated.action?.name,
                expected.attemptId,
            ) != 1
        ) {
            invalid()
        }
    }

    override fun closeOperationally(
        target: NaraRangeAttemptTargetState,
        reason: NaraRangeOperationalClosureReason,
        now: Instant,
    ) {
        if (dsl.execute(
                """
                UPDATE nara_range_collection_targets SET status='NEEDS_REVIEW'
                 WHERE id=? AND status=? AND current_attempt_id IS NOT DISTINCT FROM CAST(? AS BIGINT)
                """.trimIndent(),
                target.identity.targetId,
                target.status.name,
                target.currentAttemptId,
            ) != 1
        ) {
            invalid()
        }
        if (dsl.execute(
                "UPDATE nara_range_collection_target_groups SET reservation_status='RELEASED' WHERE target_id=? AND reservation_status='HELD'",
                target.identity.targetId,
            ) != target.identity.coveragePlan.expectedGroups.size
        ) {
            invalid()
        }
        dsl.execute(
            """
            INSERT INTO nara_range_target_operational_closures(target_id,attempt_id,reason,closed_at)
            VALUES (?,?,?,CAST(? AS TIMESTAMPTZ))
            """.trimIndent(),
            target.identity.targetId,
            target.currentAttemptId,
            reason.name,
            now.atOffset(ZoneOffset.UTC),
        )
        target.currentAttemptId?.let { id ->
            findDispatch(id)
                ?.takeIf {
                    it.state !in
                        setOf(NaraRangeDispatchState.CONFIRMED, NaraRangeDispatchState.CLOSED)
                }?.let {
                    saveDispatch(it, it.copy(state = NaraRangeDispatchState.CLOSED, token = null, tokenExpiresAt = null, action = null))
                }
        }
    }

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
}
