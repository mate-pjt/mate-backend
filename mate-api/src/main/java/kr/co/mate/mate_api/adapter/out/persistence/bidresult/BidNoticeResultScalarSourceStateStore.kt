package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultProjectionApplyResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeResultSourceStatesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** scalar source별 최신성 판정과 정상 관측 lifecycle 저장을 전담한다. */
@Component
class BidNoticeResultScalarSourceStateStore(
    private val dsl: DSLContext,
) {
    fun apply(
        bidResultId: Long,
        evidence: Evidence,
        projection: () -> Unit,
    ): BidNoticeResultProjectionApplyResult {
        requireFingerprint(evidence.contentFingerprint)
        val state = lockState(bidResultId, evidence.sourceOperation)
        val decision = decide(state, evidence.sourceVersionAt, evidence.contentFingerprint)
        if (decision != BidNoticeResultProjectionApplyResult.APPLIED) return decision
        projection()
        save(state, bidResultId, evidence)
        return BidNoticeResultProjectionApplyResult.APPLIED
    }

    private fun lockState(
        bidResultId: Long,
        sourceOperation: String,
    ): BidNoticeResultSourceStatesRecord? =
        dsl
            .selectFrom(BID_NOTICE_RESULT_SOURCE_STATES)
            .where(BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID.eq(bidResultId))
            .and(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_OPERATION.eq(sourceOperation))
            .and(BID_NOTICE_RESULT_SOURCE_STATES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()

    private fun decide(
        state: BidNoticeResultSourceStatesRecord?,
        sourceVersionAt: OffsetDateTime,
        contentFingerprint: String,
    ): BidNoticeResultProjectionApplyResult {
        val storedSourceVersionAt = state?.sourceVersionAt
        if (state == null || state.observationStatus == FETCH_FAILED || storedSourceVersionAt == null) {
            return BidNoticeResultProjectionApplyResult.APPLIED
        }
        val comparison = sourceVersionAt.toInstant().compareTo(storedSourceVersionAt.toInstant())
        if (comparison > 0) return BidNoticeResultProjectionApplyResult.APPLIED
        if (comparison < 0) return BidNoticeResultProjectionApplyResult.SUPERSEDED
        if (state.contentFingerprint == contentFingerprint) return BidNoticeResultProjectionApplyResult.DUPLICATE
        throw NaraSourcePayloadJobPermanentException("같은 BID_RESULT source version의 정규화 결과가 다릅니다.")
    }

    private fun save(
        state: BidNoticeResultSourceStatesRecord?,
        bidResultId: Long,
        evidence: Evidence,
    ) {
        val affected =
            if (state == null) {
                dsl
                    .insertInto(BID_NOTICE_RESULT_SOURCE_STATES)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID, bidResultId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_OPERATION, evidence.sourceOperation)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS, evidence.observationStatus)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_VERSION_AT, evidence.sourceVersionAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.CONTENT_FINGERPRINT, evidence.contentFingerprint)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVED_AT, evidence.observedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.LAST_NORMAL_OBSERVED_AT, evidence.observedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_PAYLOAD_ID, evidence.sourcePayloadId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.COLLECTION_TARGET_ID, evidence.targetId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.CREATED_AT, evidence.observedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.UPDATED_AT, evidence.observedAt)
                    .execute()
            } else {
                dsl
                    .update(BID_NOTICE_RESULT_SOURCE_STATES)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS, evidence.observationStatus)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_VERSION_AT, evidence.sourceVersionAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.CONTENT_FINGERPRINT, evidence.contentFingerprint)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVED_AT, evidence.observedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.LAST_NORMAL_OBSERVED_AT, evidence.observedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_PAYLOAD_ID, evidence.sourcePayloadId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.COLLECTION_TARGET_ID, evidence.targetId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.ERROR_CODE, null as String?)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.ERROR_MESSAGE, null as String?)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.UPDATED_AT, evidence.observedAt)
                    .where(BID_NOTICE_RESULT_SOURCE_STATES.ID.eq(state.id))
                    .execute()
            }
        if (affected != 1) persistenceError("BID_RESULT source state 저장 건수가 올바르지 않습니다.")
    }

    private fun requireFingerprint(value: String) {
        if (!value.matches(FINGERPRINT_PATTERN)) persistenceError("BID_RESULT fingerprint 형식이 올바르지 않습니다.")
    }

    data class Evidence(
        val sourcePayloadId: Long,
        val targetId: Long?,
        val sourceOperation: String,
        val observationStatus: String,
        val sourceVersionAt: OffsetDateTime,
        val contentFingerprint: String,
        val observedAt: OffsetDateTime,
    )

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val FETCH_FAILED = "FETCH_FAILED"
        val FINGERPRINT_PATTERN = Regex("[0-9a-f]{64}")
    }
}
