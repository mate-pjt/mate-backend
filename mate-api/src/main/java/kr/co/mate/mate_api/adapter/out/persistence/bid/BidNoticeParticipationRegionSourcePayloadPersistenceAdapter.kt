package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeParticipationRegionSourcePayloadsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

/**
 * 참가가능지역 원문 JSON과 공고별 참가가능지역 row를 PostgreSQL에 저장하는 jOOQ adapter다.
 */
@Repository
class BidNoticeParticipationRegionSourcePayloadPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeParticipationRegionSourcePayloadPort {
    private val jsonMapper = JsonMapper.builder().build()

    /**
     * requestKey가 없으면 INSERT 하고, 이미 있으면 기존 row를 duplicate 결과로 반환한다.
     */
    override fun insertIfAbsent(
        command: BidNoticeParticipationRegionSourcePayloadInsertCommand,
    ): BidNoticeParticipationRegionSourcePayloadResult {
        val inserted =
            dsl
                .insertInto(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.SOURCE, command.source)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.OPERATION, command.operation)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.REQUEST_KEY, command.requestKey)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_NO, command.bidNtceNo)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD, command.bidNtceOrd)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.REQUEST_PARAMS, JSONB.valueOf(command.requestParams.toJsonbString()))
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PAYLOAD_JSON, JSONB.valueOf(command.payloadJson.toJsonbString()))
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.FETCHED_AT, command.fetchedAt)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.STATUS, BidNoticeParticipationRegionSourcePayloadStatus.RECEIVED.name)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.REQUEST_SCOPE, command.requestScope.name)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID, command.collectionRunId)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION, command.collectionOperation?.name)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.CREATED_AT, command.savedAt)
                .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.UPDATED_AT, command.savedAt)
                .onConflict(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.REQUEST_KEY)
                .doNothing()
                .returning()
                .fetchOne()
                ?.toResult(duplicate = false)

        return inserted
            ?: findByRequestKey(command.requestKey)?.copy(duplicate = true)
            ?: persistenceError("참가가능지역 원문 JSON 저장 후 requestKey를 다시 조회할 수 없습니다. requestKey=${command.requestKey}")
    }

    /**
     * 저장 데이터 id로 참가가능지역 원문 JSON 저장 데이터를 조회한다.
     */
    override fun findById(id: Long): BidNoticeParticipationRegionSourcePayloadResult? =
        dsl
            .selectFrom(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
            .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.eq(id))
            .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetchOne()
            ?.toResult(duplicate = false)

    /**
     * 파싱 결과를 공고별 참가가능지역 row와 실패 테이블에 저장한다.
     */
    override fun normalize(command: BidNoticeParticipationRegionNormalizeCommand): BidNoticeParticipationRegionNormalizeResult {
        val bidNoticeIds = findBidNoticeIds(command.parsedItems)
        val normalizableItems = command.parsedItems.filter { bidNoticeIds[it.bidKey] != null }
        val missingBidNoticeFailures = command.parsedItems.filter { bidNoticeIds[it.bidKey] == null }.map { it.toMissingBidNoticeFailure() }

        saveParticipationRegions(
            sourcePayloadId = command.sourcePayloadId,
            items = normalizableItems,
            bidNoticeIds = bidNoticeIds,
            savedAt = command.normalizedAt,
        )

        saveFailures(command.sourcePayloadId, command.itemFailures, missingBidNoticeFailures, command.normalizedAt)

        val succeededItemCount = normalizableItems.size
        val failedItemCount = command.itemFailures.size + missingBidNoticeFailures.size
        val status = statusFor(succeededItemCount, failedItemCount)
        val payload =
            updateProcessedPayload(
                sourcePayloadId = command.sourcePayloadId,
                status = status,
                processedAt = command.normalizedAt,
                itemCount = command.itemCount,
                succeededItemCount = succeededItemCount,
                failedItemCount = failedItemCount,
            )

        return BidNoticeParticipationRegionNormalizeResult(
            sourcePayloadId = payload.id,
            requestKey = payload.requestKey,
            status = payload.status,
            itemCount = payload.itemCount,
            succeededItemCount = payload.succeededItemCount,
            failedItemCount = payload.failedItemCount,
            normalizedRegionCount = succeededItemCount,
        )
    }

    /**
     * 응답 envelope 오류처럼 item 단위로 나눌 수 없는 실패를 원문 JSON 저장 데이터에 기록한다.
     */
    override fun markBatchFailed(
        command: BidNoticeParticipationRegionSourcePayloadMarkFailedCommand,
    ): BidNoticeParticipationRegionSourcePayloadResult =
        dsl
            .update(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.STATUS, BidNoticeParticipationRegionSourcePayloadStatus.FAILED.name)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSED_AT, command.processedAt)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.SUCCEEDED_ITEM_COUNT, 0)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.FAILED_ITEM_COUNT, command.itemCount)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ERROR_MESSAGE, command.errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.UPDATED_AT, command.processedAt)
            .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.eq(command.id))
            .returning()
            .fetchOne()
            ?.toResult(duplicate = false)
            ?: persistenceError("참가가능지역 원문 JSON 저장 데이터 실패 상태를 저장할 수 없습니다. id=${command.id}")

    private fun findByRequestKey(requestKey: String): BidNoticeParticipationRegionSourcePayloadResult? =
        dsl
            .selectFrom(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
            .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.REQUEST_KEY.eq(requestKey))
            .fetchOne()
            ?.toResult(duplicate = false)

    private fun saveParticipationRegions(
        sourcePayloadId: Long,
        items: List<BidNoticeParticipationRegionNormalizeItem>,
        bidNoticeIds: Map<BidKey, Long>,
        savedAt: OffsetDateTime,
    ) {
        val queries =
            items.map { item ->
                val bidNoticeId = required(bidNoticeIds[item.bidKey], "참가가능지역을 저장할 공고 id가 없습니다. key=${item.bidKey}")

                dsl
                    .insertInto(BID_NOTICE_PARTICIPATION_REGIONS)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID, bidNoticeId)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.REGION_ID, item.regionId)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.RAW_REGION_NAME, item.rawRegionName)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.NORMALIZED_REGION_NAME, item.normalizedRegionName)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.MAPPING_STATUS, item.mappingStatus.name)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.LIMIT_SEQUENCE_NO, item.limitSequenceNo)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.SOURCE_PAYLOAD_ID, sourcePayloadId)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.CREATED_AT, savedAt)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.UPDATED_AT, savedAt)
                    .onConflict(
                        BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID,
                        DSL.coalesce(BID_NOTICE_PARTICIPATION_REGIONS.LIMIT_SEQUENCE_NO, -1),
                        BID_NOTICE_PARTICIPATION_REGIONS.RAW_REGION_NAME,
                    ).where(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
                    .doUpdate()
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.REGION_ID, item.regionId)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.NORMALIZED_REGION_NAME, item.normalizedRegionName)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.MAPPING_STATUS, item.mappingStatus.name)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.SOURCE_PAYLOAD_ID, sourcePayloadId)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_PARTICIPATION_REGIONS.UPDATED_AT, savedAt)
            }

        if (queries.isNotEmpty()) {
            dsl.batch(queries).execute()
        }
    }

    private fun saveFailures(
        sourcePayloadId: Long,
        parseFailures: List<BidNoticeParticipationRegionNormalizeFailure>,
        missingBidNoticeFailures: List<NormalizeFailure>,
        savedAt: OffsetDateTime,
    ) {
        val queries =
            parseFailures.map { it.toUpsertFailureQuery(sourcePayloadId, savedAt) } +
                missingBidNoticeFailures.map { it.toUpsertFailureQuery(sourcePayloadId, savedAt) }

        if (queries.isNotEmpty()) {
            dsl.batch(queries).execute()
        }
    }

    private fun BidNoticeParticipationRegionNormalizeFailure.toUpsertFailureQuery(
        sourcePayloadId: Long,
        savedAt: OffsetDateTime,
    ) = dsl
        .insertInto(BID_NOTICE_PARTICIPATION_REGION_FAILURES)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_PAYLOAD_ID, sourcePayloadId)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ITEM_INDEX, itemIndex)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO, bidNtceNo)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD, bidNtceOrd)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_REGION_NAME, rawRegionName)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_CODE, errorCode)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_FIELD, errorField)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toJsonbString()))
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.CREATED_AT, savedAt)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.UPDATED_AT, savedAt)
        .onConflict(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_PAYLOAD_ID, BID_NOTICE_PARTICIPATION_REGION_FAILURES.ITEM_INDEX)
        .doUpdate()
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO, bidNtceNo)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD, bidNtceOrd)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_REGION_NAME, rawRegionName)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_CODE, errorCode)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_FIELD, errorField)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toJsonbString()))
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.UPDATED_AT, savedAt)

    private fun NormalizeFailure.toUpsertFailureQuery(
        sourcePayloadId: Long,
        savedAt: OffsetDateTime,
    ) = dsl
        .insertInto(BID_NOTICE_PARTICIPATION_REGION_FAILURES)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_PAYLOAD_ID, sourcePayloadId)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ITEM_INDEX, itemIndex)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO, bidNtceNo)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD, bidNtceOrd)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_REGION_NAME, rawRegionName)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_CODE, errorCode)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_FIELD, null as String?)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toJsonbString()))
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.CREATED_AT, savedAt)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.UPDATED_AT, savedAt)
        .onConflict(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_PAYLOAD_ID, BID_NOTICE_PARTICIPATION_REGION_FAILURES.ITEM_INDEX)
        .doUpdate()
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO, bidNtceNo)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD, bidNtceOrd)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_REGION_NAME, rawRegionName)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_CODE, errorCode)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_FIELD, null as String?)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toJsonbString()))
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
        .set(BID_NOTICE_PARTICIPATION_REGION_FAILURES.UPDATED_AT, savedAt)

    private fun updateProcessedPayload(
        sourcePayloadId: Long,
        status: BidNoticeParticipationRegionSourcePayloadStatus,
        processedAt: OffsetDateTime,
        itemCount: Int,
        succeededItemCount: Int,
        failedItemCount: Int,
    ): BidNoticeParticipationRegionSourcePayloadResult =
        dsl
            .update(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.STATUS, status.name)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSED_AT, processedAt)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ITEM_COUNT, itemCount)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.SUCCEEDED_ITEM_COUNT, succeededItemCount)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.FAILED_ITEM_COUNT, failedItemCount)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ERROR_MESSAGE, null as String?)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.UPDATED_AT, processedAt)
            .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.eq(sourcePayloadId))
            .returning()
            .fetchOne()
            ?.toResult(duplicate = false)
            ?: persistenceError("참가가능지역 원문 JSON 저장 데이터 처리 상태를 저장할 수 없습니다. id=$sourcePayloadId")

    private fun findBidNoticeIds(items: List<BidNoticeParticipationRegionNormalizeItem>): Map<BidKey, Long> {
        if (items.isEmpty()) return emptyMap()

        val bidNtceNos = items.map { it.bidNtceNo }.distinct()
        val bidNtceOrds = items.map { it.bidNtceOrd }.distinct()

        return dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .from(BID_NOTICES)
            .where(BID_NOTICES.BID_NTCE_NO.`in`(bidNtceNos))
            .and(BID_NOTICES.BID_NTCE_ORD.`in`(bidNtceOrds))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetch { record ->
                BidKey(
                    bidNtceNo = required(record[BID_NOTICES.BID_NTCE_NO], "저장된 공고번호가 없습니다."),
                    bidNtceOrd = required(record[BID_NOTICES.BID_NTCE_ORD], "저장된 공고차수가 없습니다."),
                ) to required(record[BID_NOTICES.ID], "저장된 공고 id가 없습니다.")
            }.toMap()
    }

    private fun statusFor(
        succeededItemCount: Int,
        failedItemCount: Int,
    ): BidNoticeParticipationRegionSourcePayloadStatus =
        when {
            failedItemCount == 0 -> BidNoticeParticipationRegionSourcePayloadStatus.PROCESSED
            succeededItemCount == 0 -> BidNoticeParticipationRegionSourcePayloadStatus.FAILED
            else -> BidNoticeParticipationRegionSourcePayloadStatus.PARTIALLY_PROCESSED
        }

    private fun BidNoticeParticipationRegionSourcePayloadsRecord.toResult(
        duplicate: Boolean,
    ): BidNoticeParticipationRegionSourcePayloadResult =
        BidNoticeParticipationRegionSourcePayloadResult(
            id = id ?: persistenceError("저장된 참가가능지역 원문 JSON 저장 데이터 id가 없습니다."),
            requestKey = requestKey ?: persistenceError("저장된 참가가능지역 원문 JSON 저장 데이터 requestKey가 없습니다."),
            bidNtceNo = rawBidNtceNo,
            bidNtceOrd = rawBidNtceOrd,
            requestParams = requestParams.toJsonNode("저장된 참가가능지역 원문 JSON 저장 데이터 requestParams가 올바르지 않습니다."),
            payloadJson = payloadJson.toJsonNode("저장된 참가가능지역 원문 JSON 저장 데이터 payloadJson이 올바르지 않습니다."),
            fetchedAt = fetchedAt ?: persistenceError("저장된 참가가능지역 원문 JSON 저장 데이터 fetchedAt이 없습니다."),
            requestScope = toRequestScope(requestScope),
            collectionRunId = collectionRunId,
            collectionOperation = toCollectionOperation(collectionOperation),
            status = toStatus(status),
            itemCount = itemCount ?: persistenceError("저장된 참가가능지역 원문 JSON 저장 데이터 itemCount가 없습니다."),
            succeededItemCount = succeededItemCount ?: persistenceError("저장된 참가가능지역 원문 JSON 저장 데이터 succeededItemCount가 없습니다."),
            failedItemCount = failedItemCount ?: persistenceError("저장된 참가가능지역 원문 JSON 저장 데이터 failedItemCount가 없습니다."),
            errorMessage = errorMessage,
            duplicate = duplicate,
        )

    private fun toStatus(value: String?): BidNoticeParticipationRegionSourcePayloadStatus =
        try {
            BidNoticeParticipationRegionSourcePayloadStatus.valueOf(
                value ?: persistenceError("저장된 참가가능지역 원문 JSON 저장 데이터 status가 없습니다."),
            )
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 참가가능지역 원문 JSON 저장 데이터 status가 올바르지 않습니다. status=$value")
        }

    private fun toRequestScope(value: String?): BidNoticeParticipationRegionRequestScope =
        try {
            BidNoticeParticipationRegionRequestScope.valueOf(
                value ?: persistenceError("저장된 참가가능지역 원문 JSON 저장 데이터 requestScope가 없습니다."),
            )
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 참가가능지역 원문 JSON 저장 데이터 requestScope가 올바르지 않습니다. requestScope=$value")
        }

    private fun toCollectionOperation(value: String?): NaraCollectionRunOperation? {
        value ?: return null

        return try {
            NaraCollectionRunOperation.valueOf(value)
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 참가가능지역 원문 JSON 저장 데이터 수집 작업 이름이 올바르지 않습니다. operation=$value")
        }
    }

    private val BidNoticeParticipationRegionNormalizeItem.bidKey: BidKey
        get() = BidKey(bidNtceNo = bidNtceNo, bidNtceOrd = bidNtceOrd)

    private fun BidNoticeParticipationRegionNormalizeItem.toMissingBidNoticeFailure(): NormalizeFailure =
        NormalizeFailure(
            itemIndex = itemIndex,
            sourceItemKey = sourceItemKey,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            rawRegionName = rawRegionName,
            errorCode = ERROR_CODE_BID_NOTICE_NOT_FOUND,
            errorMessage = "참가가능지역 item이 가리키는 공고를 찾을 수 없습니다. bidNtceNo=$bidNtceNo, bidNtceOrd=$bidNtceOrd",
            rawItemJson = rawItemJson,
        )

    private fun JsonNode.toJsonbString(): String = toString()

    private fun JSONB?.toJsonNode(message: String): JsonNode {
        val json = this?.data() ?: persistenceError(message)

        return try {
            jsonMapper.readTree(json)
        } catch (_: JacksonException) {
            persistenceError(message)
        }
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class BidKey(
        val bidNtceNo: String,
        val bidNtceOrd: String,
    )

    private data class NormalizeFailure(
        val itemIndex: Int,
        val sourceItemKey: String,
        val bidNtceNo: String,
        val bidNtceOrd: String,
        val rawRegionName: String,
        val errorCode: String,
        val errorMessage: String,
        val rawItemJson: JsonNode,
    )

    private companion object {
        private const val RESOLUTION_OPEN = "OPEN"
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
        private const val ERROR_CODE_BID_NOTICE_NOT_FOUND = "BID_NOTICE_NOT_FOUND"
    }
}
