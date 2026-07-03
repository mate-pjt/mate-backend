package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadMarkProcessedCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.result.IndustrySourcePayloadResult
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.IndustrySourcePayloadsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_SOURCE_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * 업종 원문 snapshot을 PostgreSQL에 저장하고 처리 상태를 갱신하는 jOOQ adapter다.
 *
 * requestKey unique 제약과 ON CONFLICT DO NOTHING을 함께 사용해 중복 수집 요청을 정상 결과로 돌려준다.
 */
@Repository
class IndustrySourcePayloadPersistenceAdapter(
    private val dsl: DSLContext,
) : IndustrySourcePayloadPort {
    private val jsonMapper = JsonMapper.builder().build()

    /**
     * requestKey가 없으면 INSERT 하고, 이미 있으면 기존 row를 duplicate 결과로 반환한다.
     */
    override fun insertIfAbsent(command: IndustrySourcePayloadInsertCommand): IndustrySourcePayloadResult {
        val inserted =
            dsl
                .insertInto(INDUSTRY_SOURCE_PAYLOADS)
                .set(INDUSTRY_SOURCE_PAYLOADS.SOURCE, command.source)
                .set(INDUSTRY_SOURCE_PAYLOADS.OPERATION, command.operation)
                .set(INDUSTRY_SOURCE_PAYLOADS.REQUEST_KEY, command.requestKey)
                .set(INDUSTRY_SOURCE_PAYLOADS.REQUEST_PARAMS, JSONB.valueOf(command.requestParams.toJsonbString()))
                .set(INDUSTRY_SOURCE_PAYLOADS.PAYLOAD_JSON, JSONB.valueOf(command.payloadJson.toJsonbString()))
                .set(INDUSTRY_SOURCE_PAYLOADS.FETCHED_AT, command.fetchedAt)
                .set(INDUSTRY_SOURCE_PAYLOADS.STATUS, IndustrySourcePayloadStatus.RECEIVED.name)
                .set(INDUSTRY_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
                .onConflict(INDUSTRY_SOURCE_PAYLOADS.REQUEST_KEY)
                .doNothing()
                .returning()
                .fetchOne()
                ?.toResult(duplicate = false)

        return inserted
            ?: findByRequestKey(command.requestKey)?.copy(duplicate = true)
            ?: persistenceError("업종 source payload 저장 후 requestKey를 다시 조회할 수 없습니다. requestKey=${command.requestKey}")
    }

    /**
     * requestKey로 업종 원문 snapshot을 조회한다.
     */
    override fun findByRequestKey(requestKey: String): IndustrySourcePayloadResult? =
        dsl
            .selectFrom(INDUSTRY_SOURCE_PAYLOADS)
            .where(INDUSTRY_SOURCE_PAYLOADS.REQUEST_KEY.eq(requestKey))
            .fetchOne()
            ?.toResult(duplicate = false)

    /**
     * 정규화 성공 결과 count와 완료 시각을 저장한다.
     */
    override fun markProcessed(command: IndustrySourcePayloadMarkProcessedCommand): IndustrySourcePayloadResult =
        dsl
            .update(INDUSTRY_SOURCE_PAYLOADS)
            .set(INDUSTRY_SOURCE_PAYLOADS.STATUS, IndustrySourcePayloadStatus.PROCESSED.name)
            .set(INDUSTRY_SOURCE_PAYLOADS.PROCESSED_AT, command.processedAt)
            .set(INDUSTRY_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
            .set(INDUSTRY_SOURCE_PAYLOADS.PROCESSED_ITEM_COUNT, command.processedItemCount)
            .set(INDUSTRY_SOURCE_PAYLOADS.FAILED_ITEM_COUNT, command.failedItemCount)
            .set(INDUSTRY_SOURCE_PAYLOADS.ERROR_MESSAGE, null as String?)
            .set(INDUSTRY_SOURCE_PAYLOADS.UPDATED_AT, command.processedAt)
            .where(INDUSTRY_SOURCE_PAYLOADS.ID.eq(command.id))
            .returning()
            .fetchOne()
            ?.toResult(duplicate = false)
            ?: persistenceError("업종 source payload 성공 상태를 저장할 수 없습니다. id=${command.id}")

    /**
     * 정규화 실패 결과 count, 오류 메시지, 완료 시각을 저장한다.
     */
    override fun markFailed(command: IndustrySourcePayloadMarkFailedCommand): IndustrySourcePayloadResult =
        dsl
            .update(INDUSTRY_SOURCE_PAYLOADS)
            .set(INDUSTRY_SOURCE_PAYLOADS.STATUS, IndustrySourcePayloadStatus.FAILED.name)
            .set(INDUSTRY_SOURCE_PAYLOADS.PROCESSED_AT, command.processedAt)
            .set(INDUSTRY_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
            .set(INDUSTRY_SOURCE_PAYLOADS.PROCESSED_ITEM_COUNT, command.processedItemCount)
            .set(INDUSTRY_SOURCE_PAYLOADS.FAILED_ITEM_COUNT, command.failedItemCount)
            .set(INDUSTRY_SOURCE_PAYLOADS.ERROR_MESSAGE, command.errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
            .set(INDUSTRY_SOURCE_PAYLOADS.UPDATED_AT, command.processedAt)
            .where(INDUSTRY_SOURCE_PAYLOADS.ID.eq(command.id))
            .returning()
            .fetchOne()
            ?.toResult(duplicate = false)
            ?: persistenceError("업종 source payload 실패 상태를 저장할 수 없습니다. id=${command.id}")

    private fun IndustrySourcePayloadsRecord.toResult(duplicate: Boolean): IndustrySourcePayloadResult =
        IndustrySourcePayloadResult(
            id = id ?: persistenceError("저장된 업종 source payload id가 없습니다."),
            requestKey = requestKey ?: persistenceError("저장된 업종 source payload requestKey가 없습니다."),
            requestParams = requestParams.toJsonNode("저장된 업종 source payload requestParams가 올바르지 않습니다."),
            payloadJson = payloadJson.toJsonNode("저장된 업종 source payload payloadJson이 올바르지 않습니다."),
            fetchedAt = fetchedAt ?: persistenceError("저장된 업종 source payload fetchedAt이 없습니다."),
            status = toStatus(status),
            itemCount = itemCount ?: persistenceError("저장된 업종 source payload itemCount가 없습니다."),
            processedItemCount =
                processedItemCount
                    ?: persistenceError("저장된 업종 source payload processedItemCount가 없습니다."),
            failedItemCount =
                failedItemCount
                    ?: persistenceError("저장된 업종 source payload failedItemCount가 없습니다."),
            errorMessage = errorMessage,
            duplicate = duplicate,
        )

    private fun toStatus(value: String?): IndustrySourcePayloadStatus =
        try {
            IndustrySourcePayloadStatus.valueOf(value ?: persistenceError("저장된 업종 source payload status가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 업종 source payload status가 올바르지 않습니다. status=$value")
        }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    /**
     * JsonNode를 PostgreSQL JSONB에 넣기 위한 문자열로 바꾼다.
     */
    private fun JsonNode.toJsonbString(): String = toString()

    private fun JSONB?.toJsonNode(message: String): JsonNode {
        val json = this?.data() ?: persistenceError(message)

        return try {
            jsonMapper.readTree(json)
        } catch (_: JacksonException) {
            persistenceError(message)
        }
    }

    private companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
