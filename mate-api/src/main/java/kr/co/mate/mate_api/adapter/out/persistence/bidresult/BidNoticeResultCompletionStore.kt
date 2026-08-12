package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetOutcome
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** BID_RESULT complete가 사용하는 target, notice, Job, recheck reservation 잠금 순서를 고정한다. */
@Component
class BidNoticeResultCompletionStore(
    private val dsl: DSLContext,
) {
    fun lockForCompletion(
        collectionRunId: Long,
        completedAt: OffsetDateTime,
    ): List<BidNoticeResultReservationRecord> {
        lockTargetsAndNotices(collectionRunId)
        markDeletedNoticeTargets(collectionRunId, completedAt)
        lockJobs(collectionRunId)
        return lockReservations(collectionRunId)
    }

    fun lockReservations(collectionRunId: Long): List<BidNoticeResultReservationRecord> {
        val rows = findActiveReservations(collectionRunId)
        val stateIds = rows.map(BidNoticeResultReservationRecord::stateId).distinct().sorted()
        if (stateIds.isNotEmpty()) {
            dsl
                .select(BID_NOTICE_RESULT_RECHECK_STATES.ID)
                .from(BID_NOTICE_RESULT_RECHECK_STATES)
                .where(BID_NOTICE_RESULT_RECHECK_STATES.ID.`in`(stateIds))
                .orderBy(BID_NOTICE_RESULT_RECHECK_STATES.ID)
                .forUpdate()
                .fetch()
            dsl
                .select(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.ID)
                .from(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS)
                .where(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.ID.`in`(rows.map(BidNoticeResultReservationRecord::id)))
                .orderBy(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.ID)
                .forUpdate()
                .fetch()
        }
        return rows
    }

    fun releaseReservations(
        reservations: List<BidNoticeResultReservationRecord>,
        releasedAt: OffsetDateTime,
    ) {
        if (reservations.isEmpty()) return
        val ids = reservations.map(BidNoticeResultReservationRecord::id)
        val affected =
            dsl
                .update(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS)
                .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RELEASED_AT, releasedAt)
                .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.UPDATED_AT, releasedAt)
                .where(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.ID.`in`(ids))
                .and(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RELEASED_AT.isNull)
                .execute()
        if (affected != ids.size) persistenceError("recheck reservation 해제 건수가 올바르지 않습니다.")
    }

    fun validateReservationsReleased(collectionRunId: Long) {
        val activeCount =
            dsl.fetchCount(
                dsl
                    .selectOne()
                    .from(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS)
                    .where(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
                    .and(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RELEASED_AT.isNull),
            )
        if (activeCount > 0) {
            persistenceError("terminal BID_RESULT operation에 미해제 recheck reservation이 있습니다. count=$activeCount")
        }
    }

    private fun lockTargetsAndNotices(collectionRunId: Long) {
        val noticeIds =
            dsl
                .select(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID, BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID)
                .from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
                .orderBy(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
                .forUpdate()
                .fetch(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID)
                .filterNotNull()
                .distinct()
                .sorted()
        if (noticeIds.isEmpty()) return
        dsl
            .select(BID_NOTICES.ID)
            .from(BID_NOTICES)
            .where(BID_NOTICES.ID.`in`(noticeIds))
            .orderBy(BID_NOTICES.ID)
            .forUpdate()
            .fetch()
    }

    private fun markDeletedNoticeTargets(
        collectionRunId: Long,
        completedAt: OffsetDateTime,
    ) {
        dsl
            .update(BID_NOTICE_RESULT_COLLECTION_TARGETS)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME, BidNoticeResultTargetOutcome.NOTICE_DELETED.name)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.RESOLVED_AT, completedAt)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT, completedAt)
            .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME.eq(BidNoticeResultTargetOutcome.PENDING.name))
            .and(
                BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID.`in`(
                    dsl.select(BID_NOTICES.ID).from(BID_NOTICES).where(BID_NOTICES.DELETED_AT.isNotNull),
                ),
            ).execute()
    }

    private fun lockJobs(collectionRunId: Long) {
        dsl
            .select(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID)
            .from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .join(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .on(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PROCESSING_JOB_ID.eq(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID))
            .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .orderBy(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID)
            .forUpdate()
            .fetch()
    }

    private fun findActiveReservations(collectionRunId: Long): List<BidNoticeResultReservationRecord> =
        dsl
            .select(
                BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.ID,
                BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RECHECK_STATE_ID,
                BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.TARGET_ID,
                BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.BID_NOTICE_ID,
            ).from(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS)
            .where(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RELEASED_AT.isNull)
            .orderBy(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.ID)
            .fetch { row ->
                BidNoticeResultReservationRecord(
                    id = required(row[BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.ID], "reservation ID가 없습니다."),
                    stateId = required(row[BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RECHECK_STATE_ID], "recheck state ID가 없습니다."),
                    targetId = required(row[BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.TARGET_ID], "reservation target ID가 없습니다."),
                    noticeId = required(row[BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.BID_NOTICE_ID], "reservation notice ID가 없습니다."),
                )
            }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

data class BidNoticeResultReservationRecord(
    val id: Long,
    val stateId: Long,
    val targetId: Long,
    val noticeId: Long,
)
