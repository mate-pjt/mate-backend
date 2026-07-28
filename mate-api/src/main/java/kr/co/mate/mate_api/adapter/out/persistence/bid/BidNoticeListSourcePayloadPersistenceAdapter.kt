package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeSourcePayloadsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_SOURCE_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

@Repository
class BidNoticeListSourcePayloadPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeListSourcePayloadPort {
    private val jsonMapper = JsonMapper.builder().build()

    /**
     * requestKey가 없으면 INSERT 하고, 이미 있으면 기존 row를 조회해서 duplicate 결과로 반환한다.
     *
     * ON CONFLICT DO NOTHING을 쓰면 unique 충돌이 예외로 터지지 않는다.
     * 그래서 트랜잭션을 망가뜨리지 않고 "이미 저장된 요청"을 정상 응답으로 바꿀 수 있다.
     */
    override fun insertIfAbsent(command: BidNoticeListSourcePayloadInsertCommand): BidNoticeListSourcePayloadResult {
        val inserted =
            dsl
                .insertInto(BID_NOTICE_SOURCE_PAYLOADS)
                .set(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_JOB_ID, command.processingJobId)
                .set(BID_NOTICE_SOURCE_PAYLOADS.SOURCE, command.source)
                .set(BID_NOTICE_SOURCE_PAYLOADS.OPERATION, command.operation.name)
                .set(BID_NOTICE_SOURCE_PAYLOADS.COLLECTION_MODE, command.collectionMode.name)
                .set(BID_NOTICE_SOURCE_PAYLOADS.REQUEST_KEY, command.requestKey)
                .set(BID_NOTICE_SOURCE_PAYLOADS.REQUEST_PARAMS, JSONB.valueOf(command.requestParams.toJsonbString()))
                .set(BID_NOTICE_SOURCE_PAYLOADS.PAYLOAD_JSON, JSONB.valueOf(command.payloadJson.toJsonbString()))
                .set(BID_NOTICE_SOURCE_PAYLOADS.FETCHED_AT, command.fetchedAt)
                .set(BID_NOTICE_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
                .set(BID_NOTICE_SOURCE_PAYLOADS.COLLECTION_RUN_ID, command.collectionRunId)
                .set(BID_NOTICE_SOURCE_PAYLOADS.COLLECTION_OPERATION, command.collectionOperation?.name)
                .set(BID_NOTICE_SOURCE_PAYLOADS.CREATED_AT, command.savedAt)
                .set(BID_NOTICE_SOURCE_PAYLOADS.UPDATED_AT, command.savedAt)
                .onConflict(BID_NOTICE_SOURCE_PAYLOADS.REQUEST_KEY)
                .doNothing()
                .returning()
                .fetchOne()
                ?.toInsertResult(duplicate = false)

        return inserted
            ?: findByRequestKeyIncludingDeleted(command.requestKey)
            ?: persistenceError("원문 JSON 저장 후 requestKey를 다시 조회할 수 없습니다. requestKey=${command.requestKey}")
    }

    /** 공통 처리 Job과 연결된 활성 공고 목록 원문을 조회한다. */
    override fun findByProcessingJobId(processingJobId: Long): BidNoticeListSourcePayloadResult? =
        dsl
            .selectFrom(BID_NOTICE_SOURCE_PAYLOADS)
            .where(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_JOB_ID.eq(processingJobId))
            .and(BID_NOTICE_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetchOne()
            ?.toInsertResult(duplicate = true)

    /**
     * soft-deleted row까지 포함해서 requestKey 조회
     */
    private fun findByRequestKeyIncludingDeleted(requestKey: String): BidNoticeListSourcePayloadResult? =
        dsl
            .selectFrom(BID_NOTICE_SOURCE_PAYLOADS)
            .where(BID_NOTICE_SOURCE_PAYLOADS.REQUEST_KEY.eq(requestKey))
            .fetchOne()
            ?.toInsertResult(duplicate = true)

    /**
     * INSERT RETURNING으로 받은 jOOQ record를 서비스 응답용 결과로 바꾼다.
     */
    private fun BidNoticeSourcePayloadsRecord.toInsertResult(duplicate: Boolean): BidNoticeListSourcePayloadResult =
        BidNoticeListSourcePayloadResult(
            id = id ?: persistenceError("저장된 원문 JSON 저장 데이터 id가 없습니다."),
            processingJobId = processingJobId,
            requestKey = requestKey ?: persistenceError("저장된 원문 JSON 저장 데이터 requestKey가 없습니다."),
            payloadJson = payloadJson.toJsonNode(),
            itemCount = itemCount ?: persistenceError("저장된 원문 JSON 저장 데이터 itemCount가 없습니다."),
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation.toCollectionOperation(),
            duplicate = duplicate,
            source = source,
            sourceOperation = operation,
            collectionMode = collectionMode,
            requestParams = requestParams.toJsonNode(),
        )

    private fun JSONB?.toJsonNode(): JsonNode {
        val json = this?.data() ?: persistenceError("저장된 원문 JSON이 없습니다.")
        return try {
            jsonMapper.readTree(json)
        } catch (exception: JacksonException) {
            persistenceError("저장된 원문 JSON이 올바르지 않습니다.")
        }
    }

    private fun String?.toCollectionOperation(): NaraCollectionRunOperation? =
        this?.let { value ->
            try {
                NaraCollectionRunOperation.valueOf(value)
            } catch (exception: IllegalArgumentException) {
                persistenceError("저장된 원문 JSON의 수집 작업 이름이 올바르지 않습니다. operation=$value")
            }
        }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    /**
     * JsonNode를 PostgreSQL JSONB에 넣기 위한 문자열로 바꾼다.
     */
    private fun JsonNode.toJsonbString(): String = toString()
}
