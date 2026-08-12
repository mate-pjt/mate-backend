package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultWholeSetFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultWholeSetFinalizeResult
import kr.co.mate.mate_api.application.service.bid.bidresult.job.BidNoticeResultContentFingerprint
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeResultSourceStatesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** whole-set source별 version/fingerprint tie-break와 정상 관측 lifecycle을 저장한다. */
@Component
class BidNoticeResultWholeSetStateStore(
    private val dsl: DSLContext,
    private val fingerprint: BidNoticeResultContentFingerprint,
) {
    fun applyNoRows(
        bidResultIds: List<Long>,
        command: BidNoticeResultWholeSetFinalizeCommand,
        sourceVersionAt: OffsetDateTime,
    ): BidNoticeResultWholeSetFinalizeResult {
        if (bidResultIds.isEmpty()) return BidNoticeResultWholeSetFinalizeResult.APPLIED
        var aggregate = BidNoticeResultWholeSetFinalizeResult.DUPLICATE
        bidResultIds.distinct().sorted().forEach { bidResultId ->
            aggregate =
                combine(
                    aggregate,
                    apply(
                        bidResultId,
                        command,
                        sourceVersionAt,
                        fingerprint.create(listOf(NO_ROWS, command.sourceOperation, bidResultId)),
                        NO_ROWS,
                    ) { },
                )
        }
        return aggregate
    }

    fun apply(
        bidResultId: Long,
        command: BidNoticeResultWholeSetFinalizeCommand,
        sourceVersionAt: OffsetDateTime,
        contentFingerprint: String,
        observationStatus: String = HAS_ROWS,
        projection: () -> Unit,
    ): BidNoticeResultWholeSetFinalizeResult {
        val state = lockState(bidResultId, command)
        val decision = decide(state, sourceVersionAt, contentFingerprint)
        if (decision != BidNoticeResultWholeSetFinalizeResult.APPLIED) return decision
        projection()
        save(state, bidResultId, command, sourceVersionAt, contentFingerprint, observationStatus)
        return BidNoticeResultWholeSetFinalizeResult.APPLIED
    }

    private fun lockState(
        bidResultId: Long,
        command: BidNoticeResultWholeSetFinalizeCommand,
    ): BidNoticeResultSourceStatesRecord? =
        dsl
            .selectFrom(BID_NOTICE_RESULT_SOURCE_STATES)
            .where(BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID.eq(bidResultId))
            .and(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_OPERATION.eq(command.sourceOperation.name))
            .and(BID_NOTICE_RESULT_SOURCE_STATES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()

    private fun decide(
        state: BidNoticeResultSourceStatesRecord?,
        sourceVersionAt: OffsetDateTime,
        contentFingerprint: String,
    ): BidNoticeResultWholeSetFinalizeResult {
        if (state == null || state.observationStatus == FETCH_FAILED || state.sourceVersionAt == null) {
            return BidNoticeResultWholeSetFinalizeResult.APPLIED
        }
        val comparison = sourceVersionAt.compareTo(state.sourceVersionAt)
        if (comparison > 0) return BidNoticeResultWholeSetFinalizeResult.APPLIED
        if (comparison < 0) return BidNoticeResultWholeSetFinalizeResult.SUPERSEDED
        if (state.contentFingerprint == contentFingerprint) return BidNoticeResultWholeSetFinalizeResult.DUPLICATE
        throw NaraSourcePayloadJobPermanentException("같은 whole-set version의 정규화 결과가 다릅니다.")
    }

    private fun save(
        state: BidNoticeResultSourceStatesRecord?,
        bidResultId: Long,
        command: BidNoticeResultWholeSetFinalizeCommand,
        sourceVersionAt: OffsetDateTime,
        contentFingerprint: String,
        observationStatus: String,
    ) {
        val sourcePayloadId = latestSourcePayloadId(command.targetId)
        val affected =
            if (state == null) {
                dsl
                    .insertInto(BID_NOTICE_RESULT_SOURCE_STATES)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID, bidResultId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_OPERATION, command.sourceOperation.name)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS, observationStatus)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_VERSION_AT, sourceVersionAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.CONTENT_FINGERPRINT, contentFingerprint)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVED_AT, command.finalizedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.LAST_NORMAL_OBSERVED_AT, command.finalizedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_PAYLOAD_ID, sourcePayloadId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.COLLECTION_TARGET_ID, command.targetId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.CREATED_AT, command.finalizedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.UPDATED_AT, command.finalizedAt)
                    .execute()
            } else {
                dsl
                    .update(BID_NOTICE_RESULT_SOURCE_STATES)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS, observationStatus)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_VERSION_AT, sourceVersionAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.CONTENT_FINGERPRINT, contentFingerprint)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVED_AT, command.finalizedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.LAST_NORMAL_OBSERVED_AT, command.finalizedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_PAYLOAD_ID, sourcePayloadId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.COLLECTION_TARGET_ID, command.targetId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.ERROR_CODE, null as String?)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.ERROR_MESSAGE, null as String?)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.UPDATED_AT, command.finalizedAt)
                    .where(BID_NOTICE_RESULT_SOURCE_STATES.ID.eq(state.id))
                    .execute()
            }
        if (affected != 1) persistenceError("whole-set source state 저장 건수가 올바르지 않습니다.")
    }

    private fun latestSourcePayloadId(targetId: Long): Long =
        dsl
            .select(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID)
            .from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID.eq(targetId))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO.desc(), BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID.desc())
            .limit(1)
            .fetchOne(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID)
            ?: persistenceError("whole-set source payload를 찾을 수 없습니다.")

    private fun combine(
        current: BidNoticeResultWholeSetFinalizeResult,
        next: BidNoticeResultWholeSetFinalizeResult,
    ): BidNoticeResultWholeSetFinalizeResult =
        when {
            current == BidNoticeResultWholeSetFinalizeResult.APPLIED || next == BidNoticeResultWholeSetFinalizeResult.APPLIED ->
                BidNoticeResultWholeSetFinalizeResult.APPLIED
            current == BidNoticeResultWholeSetFinalizeResult.SUPERSEDED || next == BidNoticeResultWholeSetFinalizeResult.SUPERSEDED ->
                BidNoticeResultWholeSetFinalizeResult.SUPERSEDED
            else -> next
        }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val HAS_ROWS = "HAS_ROWS"
        const val NO_ROWS = "NO_ROWS"
        const val FETCH_FAILED = "FETCH_FAILED"
    }
}
