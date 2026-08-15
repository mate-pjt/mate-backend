package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeLicenseLimitSourcePayloadsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** 면허제한 원문 JSON의 멱등 저장과 처리 Job 기준 조회만 담당한다. */
@Repository
class BidNoticeLicenseLimitSourcePayloadPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeLicenseLimitSourcePayloadPort {
    private val jsonMapper = JsonMapper.builder().build()

    override fun insert(command: BidNoticeLicenseLimitSourcePayloadInsertCommand): BidNoticeLicenseLimitSourcePayloadResult =
        dsl
            .insertInto(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.PROCESSING_JOB_ID, command.processingJobId)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.SOURCE, command.source)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.OPERATION, command.operation)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.REQUEST_KEY, command.requestKey)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_NO, command.bidNtceNo)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD, command.bidNtceOrd)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.REQUEST_PARAMS, JSONB.valueOf(command.requestParams.toString()))
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.PAYLOAD_JSON, JSONB.valueOf(command.payloadJson.toString()))
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.FETCHED_AT, command.fetchedAt)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.REQUEST_SCOPE, command.requestScope.name)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_RUN_ID, command.collectionRunId)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_OPERATION, command.collectionOperation?.name)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.CREATED_AT, command.savedAt)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.UPDATED_AT, command.savedAt)
            .returning()
            .fetchOne()
            ?.toResult()
            ?: persistenceError("면허제한 원문 JSON을 저장할 수 없습니다. requestKey=${command.requestKey}")

    override fun findByProcessingJobId(processingJobId: Long): BidNoticeLicenseLimitSourcePayloadResult? =
        dsl
            .selectFrom(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
            .where(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.PROCESSING_JOB_ID.eq(processingJobId))
            .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetchOne()
            ?.toResult()

    private fun BidNoticeLicenseLimitSourcePayloadsRecord.toResult(): BidNoticeLicenseLimitSourcePayloadResult =
        BidNoticeLicenseLimitSourcePayloadResult(
            id = id ?: persistenceError("저장된 면허제한 원문 JSON 저장 데이터 id가 없습니다."),
            processingJobId = processingJobId ?: persistenceError("저장된 면허제한 원문 processingJobId가 없습니다."),
            requestKey = requestKey ?: persistenceError("저장된 면허제한 원문 requestKey가 없습니다."),
            bidNtceNo = rawBidNtceNo,
            bidNtceOrd = rawBidNtceOrd,
            requestParams = requestParams.toJsonNode("저장된 면허제한 원문 requestParams가 올바르지 않습니다."),
            payloadJson = payloadJson.toJsonNode("저장된 면허제한 원문 payloadJson이 올바르지 않습니다."),
            fetchedAt = fetchedAt ?: persistenceError("저장된 면허제한 원문 fetchedAt이 없습니다."),
            requestScope = enumValue(requestScope, "requestScope"),
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation?.let { enumValue<NaraCollectionRunOperation>(it, "collectionOperation") },
            itemCount = itemCount ?: persistenceError("저장된 면허제한 원문 itemCount가 없습니다."),
        )

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        field: String,
    ): T =
        try {
            enumValueOf(value ?: persistenceError("저장된 면허제한 원문 $field 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 면허제한 원문 $field 값이 올바르지 않습니다. value=$value")
        }

    private fun JSONB?.toJsonNode(message: String): JsonNode =
        try {
            jsonMapper.readTree(this?.data() ?: persistenceError(message))
        } catch (_: JacksonException) {
            persistenceError(message)
        }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
