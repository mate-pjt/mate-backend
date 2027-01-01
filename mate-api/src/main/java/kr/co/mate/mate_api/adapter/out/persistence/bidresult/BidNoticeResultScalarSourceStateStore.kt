package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultProjectionApplyResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeResultSourceStatesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SUMMARY_DISCOVERIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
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
        val decision =
            if (evidence.openingItemIndex != null && state != null && changedWithinSameVersion(state, evidence)) {
                decideByFetchedAt(state, evidence, evidence.openingItemIndex)
            } else {
                decide(state, evidence.sourceVersionAt, evidence.contentFingerprint)
            }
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

    /** 이미 정상 저장된 원문과 입력일시는 같고 내용만 다른, 다른 원문인지 확인한다. */
    private fun changedWithinSameVersion(
        state: BidNoticeResultSourceStatesRecord,
        evidence: Evidence,
    ): Boolean =
        state.observationStatus != FETCH_FAILED &&
            state.sourceVersionAt?.isEqual(evidence.sourceVersionAt) == true &&
            state.contentFingerprint != evidence.contentFingerprint &&
            state.sourcePayloadId != evidence.sourcePayloadId

    /**
     * 입력일시가 같은데 내용이 다른 개찰 요약 중 어느 쪽이 최신인지 원문을 받은 시각으로 정한다.
     *
     * 나라장터는 입력일시를 그대로 둔 채 안내 문구만 고치므로, 실패로 처리하면 최종 낙찰자를 더는 확인하지 못한다.
     * 저장된 내용과 같아서 넘어간 응답도 비교에 넣어, 그 사이에 받은 예전 응답이 늦게 처리돼도 덮지 않게 한다.
     * 입력일시가 달라 무시한 응답은 늦게 받았더라도 최신이 아니므로 비교에서 뺀다.
     */
    private fun decideByFetchedAt(
        state: BidNoticeResultSourceStatesRecord,
        evidence: Evidence,
        itemIndex: Int,
    ): BidNoticeResultProjectionApplyResult {
        val incoming =
            dsl
                .select(BID_NOTICE_RESULT_SOURCE_PAYLOADS.FETCHED_AT, inputAt(DSL.`val`(itemIndex)))
                .from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
                .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID.eq(evidence.sourcePayloadId))
                .fetchOne()
                ?: persistenceError("BID_RESULT 원문을 찾을 수 없습니다.")
        val fetchedAt = incoming.value1() ?: persistenceError("BID_RESULT 원문의 수집 시각을 찾을 수 없습니다.")
        // 원문 표 전체를 읽지 않도록 비교할 원문 ID를 먼저 하나의 목록으로 모은다.
        val seenPayloadIds =
            dsl
                .select(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.SOURCE_PAYLOAD_ID)
                .from(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES)
                .join(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
                .on(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.SOURCE_PAYLOAD_ID))
                .where(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.BID_RESULT_ID.eq(state.bidResultId))
                .and(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.SOURCE_OPERATION.eq(evidence.sourceOperation))
                .and(inputAt(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.SOURCE_ITEM_INDEX).isNotDistinctFrom(incoming.value2()))
                .unionAll(dsl.select(DSL.`val`(state.sourcePayloadId)))
        val latestSeenAt =
            dsl
                .select(DSL.max(BID_NOTICE_RESULT_SOURCE_PAYLOADS.FETCHED_AT))
                .from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
                .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID.`in`(seenPayloadIds))
                .fetchOne()
                ?.value1()
                ?: persistenceError("저장된 BID_RESULT 원문의 수집 시각을 찾을 수 없습니다.")
        return if (fetchedAt.isAfter(latestSeenAt)) {
            BidNoticeResultProjectionApplyResult.APPLIED
        } else {
            BidNoticeResultProjectionApplyResult.SUPERSEDED
        }
    }

    /**
     * 원문 안에서 [itemIndex]번째 항목의 입력일시를 비교할 수 있게 숫자만 남겨 읽는다.
     *
     * 수집 코드가 받아들이는 `items` 배열, `items.item` 배열, `items.item` 한 건을 모두 읽고, 공백만 다른 입력일시는 같게 본다.
     */
    private fun inputAt(itemIndex: Field<Int?>): Field<String?> =
        DSL.field(
            """
            regexp_replace(
                coalesce(
                    {0} #>> array['response', 'body', 'items', {1}::text, 'inptDt'],
                    {0} #>> array['response', 'body', 'items', 'item', {1}::text, 'inptDt'],
                    {0} #>> array['response', 'body', 'items', 'item', 'inptDt']
                ),
                '[^0-9]', '', 'g'
            )
            """.trimIndent(),
            String::class.java,
            BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAYLOAD_JSON,
            itemIndex,
        )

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

    /** [openingItemIndex]는 개찰 요약에만 있는 원문 속 순서다. 있으면 입력일시가 같고 내용이 다를 때 실패하지 않고 나중에 받은 원문을 최신으로 본다. */
    data class Evidence(
        val sourcePayloadId: Long,
        val targetId: Long?,
        val sourceOperation: String,
        val observationStatus: String,
        val sourceVersionAt: OffsetDateTime,
        val contentFingerprint: String,
        val observedAt: OffsetDateTime,
        val openingItemIndex: Int? = null,
    )

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val FETCH_FAILED = "FETCH_FAILED"
        val FINGERPRINT_PATTERN = Regex("[0-9a-f]{64}")
    }
}
