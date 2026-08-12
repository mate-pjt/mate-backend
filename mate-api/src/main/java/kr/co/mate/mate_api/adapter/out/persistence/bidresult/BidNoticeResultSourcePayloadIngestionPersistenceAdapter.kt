package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadIngestionPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultLogicalPageQuery
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultSourcePayloadRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeResultSourcePayloadsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_TARGET_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

/** BID_RESULT 접수 transaction에서 논리 page 조회, 원문 insert와 target 수신 완료를 저장한다. */
@Repository
class BidNoticeResultSourcePayloadIngestionPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeResultSourcePayloadIngestionPort {
    private val jsonMapper = JsonMapper.builder().build()

    override fun findLogicalPageIncludingDeleted(query: BidNoticeResultLogicalPageQuery): BidNoticeResultSourcePayloadRecord? {
        var condition =
            BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID
                .eq(query.collectionRunId)
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION.eq(query.sourceOperation.name))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.BUSINESS_TYPE.eq(query.businessType.name))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.REQUEST_SCOPE.eq(query.requestScope.name))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO.eq(query.pageNo))
        condition =
            if (query.targetId == null) {
                condition.and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID.isNull)
            } else {
                condition.and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID.eq(query.targetId))
            }
        return dsl
            .selectFrom(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .where(condition)
            .orderBy(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID.desc())
            .limit(1)
            .fetchOne()
            ?.toResult()
    }

    override fun establishExpectedPageCount(
        targetId: Long,
        expectedPageCount: Int,
        updatedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(BID_NOTICE_RESULT_COLLECTION_TARGETS)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.EXPECTED_PAYLOAD_COUNT, expectedPageCount)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT, updatedAt)
            .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.eq(targetId))
            .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME.eq(PENDING))
            .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.EXPECTED_PAYLOAD_COUNT.isNull)
            .execute() == 1

    override fun insert(command: BidNoticeResultSourcePayloadInsertCommand): BidNoticeResultSourcePayloadRecord {
        val record =
            dsl
                .insertInto(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PROCESSING_JOB_ID, command.processingJobId)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.REQUEST_KEY, command.requestKey)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE, NARA)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION, command.sourceOperation.name)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.REQUEST_SCOPE, command.requestScope.name)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.BUSINESS_TYPE, command.businessType.name)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.REQUEST_PARAMS, JSONB.valueOf(command.requestParams.toString()))
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAYLOAD_JSON, JSONB.valueOf(command.payloadJson.toString()))
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.FETCHED_AT, command.fetchedAt)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID, command.collectionRunId)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_OPERATION, BID_RESULT)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO, command.pageNo)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID, command.targetId)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.TARGET_PAGE_COUNT, command.targetPageCount)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.CREATED_AT, command.savedAt)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOADS.UPDATED_AT, command.savedAt)
                .returning()
                .fetchOne() ?: persistenceError("BID_RESULT 원문을 저장할 수 없습니다.")
        command.targetId?.let { targetId ->
            val linked =
                dsl
                    .insertInto(BID_NOTICE_RESULT_TARGET_PAYLOADS)
                    .set(BID_NOTICE_RESULT_TARGET_PAYLOADS.TARGET_ID, targetId)
                    .set(BID_NOTICE_RESULT_TARGET_PAYLOADS.SOURCE_PAYLOAD_ID, record.id)
                    .set(BID_NOTICE_RESULT_TARGET_PAYLOADS.CREATED_AT, command.savedAt)
                    .execute()
            if (linked != 1) persistenceError("BID_RESULT direct target과 원문을 연결할 수 없습니다.")
        }
        return record.toResult()
    }

    override fun hasActiveWindowFirstPage(query: BidNoticeResultLogicalPageQuery): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
                .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(query.collectionRunId))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION.eq(query.sourceOperation.name))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.BUSINESS_TYPE.eq(query.businessType.name))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.REQUEST_SCOPE.eq(query.requestScope.name))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO.eq(1))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID.isNull)
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull),
        )

    override fun markSourceReceivedIfComplete(
        targetId: Long,
        expectedPageCount: Int,
        resolvedAt: OffsetDateTime,
    ): Boolean {
        val pages =
            dsl
                .select(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO, BID_NOTICE_RESULT_SOURCE_PAYLOADS.TARGET_PAGE_COUNT)
                .from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
                .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID.eq(targetId))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .orderBy(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO)
                .fetch()
        if (pages.size < expectedPageCount) return false
        if (pages.size != expectedPageCount ||
            pages.map { it[BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO] }.toSet() != (1..expectedPageCount).toSet() ||
            pages.any { it[BID_NOTICE_RESULT_SOURCE_PAYLOADS.TARGET_PAGE_COUNT] != expectedPageCount }
        ) {
            persistenceError("BID_RESULT target의 활성 page 집합이 expectedPayloadCount와 다릅니다.")
        }
        val affected =
            dsl
                .update(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME, SOURCE_RECEIVED)
                .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.RESOLVED_AT, resolvedAt)
                .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT, resolvedAt)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.eq(targetId))
                .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME.eq(PENDING))
                .execute()
        if (affected != 1) persistenceError("BID_RESULT target SOURCE_RECEIVED 전이 건수가 올바르지 않습니다.")
        return true
    }

    private fun BidNoticeResultSourcePayloadsRecord.toResult() =
        BidNoticeResultSourcePayloadRecord(
            id = required(id, "BID_RESULT 원문 ID가 없습니다."),
            processingJobId = required(processingJobId, "BID_RESULT Job ID가 없습니다."),
            requestKey = required(requestKey, "BID_RESULT requestKey가 없습니다."),
            sourceOperation = enumValue(sourceOperation, "BID_RESULT source operation"),
            requestScope = enumValue(requestScope, "BID_RESULT request scope"),
            businessType = enumValue(businessType, "BID_RESULT business type"),
            requestParams = requestParams.toJsonNode("BID_RESULT requestParams가 없습니다."),
            payloadJson = payloadJson.toJsonNode("BID_RESULT payloadJson이 없습니다."),
            fetchedAt = required(fetchedAt, "BID_RESULT fetchedAt이 없습니다."),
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

    private companion object {
        const val NARA = "NARA"
        const val BID_RESULT = "BID_RESULT"
        const val PENDING = "PENDING"
        const val SOURCE_RECEIVED = "SOURCE_RECEIVED"
    }
}
