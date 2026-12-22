package kr.co.mate.mate_api.adapter.out.persistence.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeAValueComponentDefinitionResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeBaseAmountSourcePayloadsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** 기초금액 원문 보존·조회와 승인된 A 구성항목 정의 조회를 담당한다. */
@Repository
class BidNoticeBaseAmountSourcePayloadPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeBaseAmountSourcePayloadPort {
    // 단가계약 소수 기초금액(bssamt)이 따옴표 없는 숫자로 저장돼 있어도 double로 거치지 않고 그대로 읽는다.
    private val jsonMapper = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build()

    /** 기초금액 원문과 processing Job 연결을 저장하고 저장 결과를 반환한다. */
    override fun insert(command: BidNoticeBaseAmountSourcePayloadInsertCommand): BidNoticeBaseAmountSourcePayloadResult =
        dsl
            .insertInto(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID, command.processingJobId)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_RUN_ID, command.collectionRunId)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_OPERATION, command.collectionOperation.name)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.SOURCE_OPERATION, command.sourceOperation.name)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.BUSINESS_TYPE, command.businessType.name)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_SCOPE, command.requestScope.name)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_KEY, command.requestKey)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_PARAMS, JSONB.valueOf(command.requestParams.toJson()))
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.TARGET_BID_NOTICE_ID, command.targetBidNoticeId)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUESTED_BID_NTCE_NO, command.requestedBidNtceNo)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUESTED_BID_NTCE_ORD, command.requestedBidNtceOrd)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.MANUAL_COLLECTION_REQUEST_ID, command.manualCollectionRequestId)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PAYLOAD_JSON, JSONB.valueOf(command.payloadJson.toJson()))
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT, command.fetchedAt)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.CREATED_AT, command.savedAt)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.UPDATED_AT, command.savedAt)
            .returning()
            .fetchOne()
            ?.toResult()
            ?: persistenceError("기초금액 원문 JSON을 저장할 수 없습니다. requestKey=${command.requestKey}")

    /** processing Job ID로 활성 원문을 조회한다. */
    override fun findByProcessingJobId(processingJobId: Long): BidNoticeBaseAmountSourcePayloadResult? =
        dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
            .where(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID.eq(processingJobId))
            .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetchOne()
            ?.toResult()

    /** 승인 상태인 A 구성항목 정의를 persistence 값에서 application 결과로 변환한다. */
    override fun findComponentDefinitions(): List<BidNoticeAValueComponentDefinitionResult> =
        dsl
            .selectFrom(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
            .where(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.REVIEW_STATUS.eq(REVIEW_APPROVED))
            .fetch { record ->
                BidNoticeAValueComponentDefinitionResult(
                    id = required(record.id, "A 구성항목 정의 ID가 없습니다."),
                    sourceAmountField = required(record.sourceAmountField, "A 구성항목 원문 필드가 없습니다."),
                    inclusionMode = required(record.inclusionMode, "A 구성항목 포함 방식이 없습니다."),
                    sourceFlagField = record.sourceFlagField,
                    effectiveFrom = record.effectiveFrom,
                    effectiveTo = record.effectiveTo,
                )
            }

    /** source payload record를 application 조회 결과로 변환한다. */
    private fun BidNoticeBaseAmountSourcePayloadsRecord.toResult(): BidNoticeBaseAmountSourcePayloadResult =
        BidNoticeBaseAmountSourcePayloadResult(
            id = required(id, "저장된 기초금액 원문 ID가 없습니다."),
            processingJobId = required(processingJobId, "저장된 기초금액 Job ID가 없습니다."),
            collectionRunId = required(collectionRunId, "저장된 기초금액 수집 실행 ID가 없습니다."),
            collectionOperation = collectionOperation.toEnum("저장된 기초금액 수집 작업이 올바르지 않습니다."),
            sourceOperation = sourceOperation.toEnum("저장된 기초금액 원문 API가 올바르지 않습니다."),
            businessType = businessType.toEnum("저장된 기초금액 업무 유형이 올바르지 않습니다."),
            requestScope = requestScope.toEnum("저장된 기초금액 요청 범위가 올바르지 않습니다."),
            requestKey = required(requestKey, "저장된 기초금액 requestKey가 없습니다."),
            requestParams = requestParams.toJsonNode("저장된 기초금액 요청 파라미터가 올바르지 않습니다."),
            targetBidNoticeId = targetBidNoticeId,
            requestedBidNtceNo = requestedBidNtceNo,
            requestedBidNtceOrd = requestedBidNtceOrd,
            manualCollectionRequestId = manualCollectionRequestId,
            itemCount = required(itemCount, "저장된 기초금액 item 수가 없습니다."),
            payloadJson = payloadJson.toJsonNode("저장된 기초금액 원문 JSON이 올바르지 않습니다."),
            fetchedAt = required(fetchedAt, "저장된 기초금액 조회 시각이 없습니다."),
        )

    /** application JSON tree를 저장 가능한 문자열로 직렬화한다. */
    private fun JsonNode.toJson(): String =
        try {
            jsonMapper.writeValueAsString(this)
        } catch (exception: JacksonException) {
            persistenceError("기초금액 JSON을 저장 형식으로 변환할 수 없습니다.")
        }

    /** PostgreSQL JSONB를 application JSON tree로 복원한다. */
    private fun JSONB?.toJsonNode(message: String): JsonNode =
        try {
            jsonMapper.readTree(required(this, message).data())
        } catch (exception: JacksonException) {
            persistenceError(message)
        }

    /** DB enum 문자열을 복원하고 알 수 없는 값은 persistence 불변식 위반으로 처리한다. */
    private inline fun <reified T : Enum<T>> String?.toEnum(message: String): T =
        try {
            enumValueOf(required(this, message))
        } catch (exception: IllegalArgumentException) {
            persistenceError(message)
        }

    /** persistence mapping에 필수인 값을 검증한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** persistence 불변식 위반을 내부 오류 계약으로 통일한다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        private const val REVIEW_APPROVED = "APPROVED"
    }
}
