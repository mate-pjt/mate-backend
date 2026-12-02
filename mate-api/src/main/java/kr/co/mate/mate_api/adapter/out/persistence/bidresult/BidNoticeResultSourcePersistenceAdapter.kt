package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFinalizationContextPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultNoticeKey
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultLockedTarget
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultParentNotice
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultSourcePayloadRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeResultSourcePayloadsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

/** BID_RESULT 원문과 finalization 잠금 context를 조회한다. */
@Repository
class BidNoticeResultSourcePersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeResultSourcePayloadPort,
    BidNoticeResultFinalizationContextPort {
    private val jsonMapper = JsonMapper.builder().build()

    override fun findByProcessingJobId(processingJobId: Long): BidNoticeResultSourcePayloadRecord? =
        dsl
            .selectFrom(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PROCESSING_JOB_ID.eq(processingJobId))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetchOne()
            ?.toResult()

    override fun findForUpdate(sourcePayloadId: Long): BidNoticeResultSourcePayloadRecord? =
        dsl
            .selectFrom(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID.eq(sourcePayloadId))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?.toResult()

    override fun findTarget(targetId: Long): BidNoticeResultLockedTarget? = findTarget(targetId, forUpdate = false)

    override fun findTargetForUpdate(targetId: Long): BidNoticeResultLockedTarget? = findTarget(targetId, forUpdate = true)

    private fun findTarget(
        targetId: Long,
        forUpdate: Boolean,
    ): BidNoticeResultLockedTarget? {
        val query =
            dsl
                .selectFrom(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.eq(targetId))
        val target = if (forUpdate) query.forUpdate().fetchOne() else query.fetchOne()
        return target?.let { target ->
            val notice =
                dsl
                    .select(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
                    .from(BID_NOTICES)
                    .where(BID_NOTICES.ID.eq(target.bidNoticeId))
                    .and(BID_NOTICES.DELETED_AT.isNull)
                    .fetchOne() ?: persistenceError("BID_RESULT target의 활성 공고가 없습니다.")
            val result =
                target.bidResultId?.let { resultId ->
                    dsl
                        .select(BID_NOTICE_RESULTS.BID_CLSFC_NO, BID_NOTICE_RESULTS.RBID_NO)
                        .from(BID_NOTICE_RESULTS)
                        .where(BID_NOTICE_RESULTS.ID.eq(resultId))
                        .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                        .fetchOne() ?: persistenceError("BID_RESULT target의 활성 결과 실행이 없습니다.")
                }
            BidNoticeResultLockedTarget(
                id = required(target.id, "BID_RESULT target ID가 없습니다."),
                collectionRunId = required(target.collectionRunId, "BID_RESULT target Run ID가 없습니다."),
                targetStage = enumValue(target.targetStage, "BID_RESULT target stage"),
                sourceOperation = enumValue(target.sourceOperation, "BID_RESULT target source operation"),
                bidNoticeId = required(target.bidNoticeId, "BID_RESULT target 공고 ID가 없습니다."),
                bidNoticeNo = required(notice[BID_NOTICES.BID_NTCE_NO], "BID_RESULT target 공고번호가 없습니다."),
                bidNoticeOrder = required(notice[BID_NOTICES.BID_NTCE_ORD], "BID_RESULT target 공고차수가 없습니다."),
                bidResultId = target.bidResultId,
                bidClassificationNo = result?.get(BID_NOTICE_RESULTS.BID_CLSFC_NO),
                rebidNo = result?.get(BID_NOTICE_RESULTS.RBID_NO),
                businessType = enumValue(target.businessType, "BID_RESULT target 업무 유형"),
                directRequestKey = required(target.directRequestKey, "BID_RESULT target requestKey가 없습니다."),
                expectedPayloadCount = target.expectedPayloadCount,
                outcome = required(target.outcome, "BID_RESULT target outcome이 없습니다."),
            )
        }
    }

    override fun findActiveNoticesForUpdate(
        keys: Set<BidNoticeResultNoticeKey>,
    ): Map<BidNoticeResultNoticeKey, BidNoticeResultParentNotice> {
        if (keys.isEmpty()) return emptyMap()
        val sorted = keys.sortedWith(compareBy(BidNoticeResultNoticeKey::bidNoticeNo, BidNoticeResultNoticeKey::bidNoticeOrder))
        val condition =
            sorted
                .map { key ->
                    BID_NOTICES.BID_NTCE_NO.eq(key.bidNoticeNo).and(BID_NOTICES.BID_NTCE_ORD.eq(key.bidNoticeOrder))
                }.reduce { left, right -> left.or(right) }
        return dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD, BID_NOTICES.BID_TYPE)
            .from(BID_NOTICES)
            .where(condition)
            .and(BID_NOTICES.DELETED_AT.isNull)
            // 여러 결과가 같은 공고들을 함께 확인해도 항상 공고 ID가 작은 순서로 잠가 교착을 피한다.
            .orderBy(BID_NOTICES.ID)
            .forUpdate()
            .fetch()
            .associate { row ->
                val key =
                    BidNoticeResultNoticeKey(
                        required(row[BID_NOTICES.BID_NTCE_NO], "공고번호가 없습니다."),
                        required(row[BID_NOTICES.BID_NTCE_ORD], "공고차수가 없습니다."),
                    )
                key to
                    BidNoticeResultParentNotice(
                        id = required(row[BID_NOTICES.ID], "공고 ID가 없습니다."),
                        bidNoticeNo = key.bidNoticeNo,
                        bidNoticeOrder = key.bidNoticeOrder,
                        businessType = enumValue(row[BID_NOTICES.BID_TYPE], "공고 업무 유형"),
                    )
            }
    }

    override fun findTargetResultIdsForUpdate(targetId: Long): List<Long> =
        dsl
            .select(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID)
            .from(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS)
            .where(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.TARGET_ID.eq(targetId))
            .orderBy(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID)
            .forUpdate()
            .fetch(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID)
            .filterNotNull()

    override fun markTargetNoData(
        targetId: Long,
        resolvedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(BID_NOTICE_RESULT_COLLECTION_TARGETS)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME, "NO_DATA")
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.RESOLVED_AT, resolvedAt)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT, resolvedAt)
            .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.eq(targetId))
            .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME.eq("SOURCE_RECEIVED"))
            .execute() == 1

    private fun BidNoticeResultSourcePayloadsRecord.toResult() =
        BidNoticeResultSourcePayloadRecord(
            id = required(id, "BID_RESULT 원문 ID가 없습니다."),
            processingJobId = required(processingJobId, "BID_RESULT Job ID가 없습니다."),
            requestKey = required(requestKey, "BID_RESULT requestKey가 없습니다."),
            sourceOperation = enumValue(sourceOperation, "BID_RESULT source operation"),
            requestScope = enumValue(requestScope, "BID_RESULT request scope"),
            businessType = enumValue(businessType, "BID_RESULT 업무 유형"),
            requestParams = requestParams.toJsonNode("BID_RESULT 요청 파라미터가 없습니다."),
            payloadJson = payloadJson.toJsonNode("BID_RESULT 원문 JSON이 없습니다."),
            fetchedAt = required(fetchedAt, "BID_RESULT 수집 시각이 없습니다."),
            collectionRunId = required(collectionRunId, "BID_RESULT Run ID가 없습니다."),
            pageNo = required(pageNo, "BID_RESULT pageNo가 없습니다."),
            collectionTargetId = collectionTargetId,
            targetPageCount = targetPageCount,
            itemCount = required(itemCount, "BID_RESULT itemCount가 없습니다."),
        )

    private fun JSONB?.toJsonNode(message: String): JsonNode =
        try {
            jsonMapper.readTree(this?.data() ?: persistenceError(message))
        } catch (_: JacksonException) {
            persistenceError("저장된 BID_RESULT JSON이 올바르지 않습니다.")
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
