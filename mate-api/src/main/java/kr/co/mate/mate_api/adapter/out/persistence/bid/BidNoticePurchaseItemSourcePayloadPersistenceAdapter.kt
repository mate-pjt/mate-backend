package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemSourcePayloadRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemFinalizeResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemTargetOutcome
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticePurchaseItemSourcePayloadsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.Query
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** 구매품목 원문, target 연결, staging과 item 실패를 jOOQ로 저장한다. */
@Repository
class BidNoticePurchaseItemSourcePayloadPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticePurchaseItemSourcePayloadPort {
    private val jsonMapper = JsonMapper.builder().build()

    override fun insert(command: PurchaseItemSourcePayloadInsertCommand): PurchaseItemSourcePayloadRecord =
        dsl
            .insertInto(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.PROCESSING_JOB_ID, command.processingJobId)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.REQUEST_KEY, command.requestKey)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.SOURCE, command.source)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.SOURCE_OPERATION, command.sourceOperation)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.COLLECTION_MODE, command.collectionMode)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.REQUEST_PARAMS, JSONB.valueOf(command.requestParams.toString()))
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.PAYLOAD_JSON, JSONB.valueOf(command.payloadJson.toString()))
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.FETCHED_AT, command.fetchedAt)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.COLLECTION_RUN_ID, command.collectionRunId)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.COLLECTION_OPERATION, NaraCollectionRunOperation.PURCHASE_ITEM.name)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.BUSINESS_TYPE, command.businessType.name)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.QUERY_TYPE, command.queryType.name)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.PAGE_NO, command.pageNo)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.COLLECTION_TARGET_ID, command.collectionTargetId)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.TARGET_PAGE_COUNT, command.targetPageCount)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.MANUAL_COLLECTION_REQUEST_ID, command.manualCollectionRequestId)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.CREATED_AT, command.savedAt)
            .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.UPDATED_AT, command.savedAt)
            .returning()
            .fetchOne()
            ?.toRecord() ?: persistenceError("구매품목 원문을 저장할 수 없습니다.")

    override fun findByProcessingJobId(processingJobId: Long): PurchaseItemSourcePayloadRecord? =
        dsl
            .selectFrom(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS)
            .where(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.PROCESSING_JOB_ID.eq(processingJobId))
            .and(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetchOne()
            ?.toRecord()

    override fun finalize(command: PurchaseItemFinalizeCommand): PurchaseItemFinalizeResult {
        val source =
            dsl
                .selectFrom(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS)
                .where(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.ID.eq(command.sourcePayloadId))
                .and(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne()
                ?: persistenceError("완료할 구매품목 원문을 찾을 수 없습니다.")
        val targetIds =
            (
                command.rows.map { it.targetId } + command.failures.mapNotNull { it.targetId } +
                    listOfNotNull(command.directTargetId)
            ).distinct().sorted()
        val targets =
            if (targetIds.isEmpty()) {
                emptyMap()
            } else {
                dsl
                    .selectFrom(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                    .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.`in`(targetIds))
                    .orderBy(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID)
                    .forUpdate()
                    .fetch()
                    .associateBy { required(it.id, "target ID가 없습니다.") }
            }
        if (targets.size != targetIds.size) persistenceError("원문 처리 결과의 target 일부를 찾을 수 없습니다.")

        if (source.queryType == NaraBidNoticeQueryType.BID_NOTICE_NO.name && command.directTargetId != null) {
            dsl
                .update(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES)
                .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.RESOLUTION_STATUS, "RESOLVED")
                .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.RESOLVED_AT, command.processedAt)
                .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.UPDATED_AT, command.processedAt)
                .where(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.COLLECTION_TARGET_ID.eq(command.directTargetId))
                .and(
                    BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.SOURCE_PAYLOAD_ID.`in`(
                        dsl
                            .select(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.ID)
                            .from(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS)
                            .where(
                                BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.QUERY_TYPE.eq(
                                    NaraBidNoticeQueryType.REGISTERED_AT.name,
                                ),
                            ),
                    ),
                ).and(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.RESOLUTION_STATUS.eq("OPEN"))
                .execute()
        }
        val targetPayloadQueries =
            targetIds.map { targetId ->
                dsl
                    .insertInto(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS)
                    .set(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID, targetId)
                    .set(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                    .set(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.CREATED_AT, command.processedAt)
                    .onDuplicateKeyIgnore()
            }
        executeIdempotentBatch(targetPayloadQueries, "target-source 연결")

        val sortedRows =
            command.rows.sortedWith(
                compareBy({ it.targetId }, { it.itemIndex }),
            )
        ensureUniqueKeys(sortedRows.map { it.targetId to it.itemIndex }, "staging target/item")
        val stagingQueries =
            sortedRows.map { row ->
                dsl
                    .insertInto(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.TARGET_ID, row.targetId)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.SOURCE_ITEM_INDEX, row.itemIndex)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.BID_CLSFC_NO, row.bidClsfcNo)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.PRODUCT_SEQUENCE_NO, row.productSequenceNo)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.ITEM_CLASSIFICATION_NO, row.itemClassificationNo)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.ITEM_CLASSIFICATION_NAME, row.itemClassificationName)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.DETAILED_ITEM_NO, row.detailedItemNo)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.DETAILED_ITEM_NAME, row.detailedItemName)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.SPECIFICATION, row.specification)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.QUANTITY, row.quantity)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.UNIT, row.unit)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.UNIT_PRICE, row.unitPrice)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.DELIVERY_DEADLINE, row.deliveryDeadline)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.DELIVERY_DAYS, row.deliveryDays)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.DELIVERY_PLACE, row.deliveryPlace)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.DELIVERY_CONDITION, row.deliveryCondition)
                    .set(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.CREATED_AT, command.processedAt)
                    .onDuplicateKeyIgnore()
            }
        executeIdempotentBatch(stagingQueries, "staging")

        val sortedFailures =
            command.failures.sortedWith(
                compareBy({ it.itemIndex }, { it.targetId ?: Long.MIN_VALUE }),
            )
        ensureUniqueKeys(sortedFailures.map { it.itemIndex }, "failure source/item")
        val failureQueries =
            sortedFailures.map { failure ->
                dsl
                    .insertInto(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES)
                    .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                    .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.ITEM_INDEX, failure.itemIndex)
                    .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.COLLECTION_TARGET_ID, failure.targetId)
                    .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.ERROR_CODE, failure.errorCode)
                    .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.ERROR_FIELD, failure.errorField)
                    .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.ERROR_MESSAGE, failure.errorMessage.take(1000))
                    .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(failure.rawItemJson.toString()))
                    .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.RESOLUTION_STATUS, "OPEN")
                    .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.CREATED_AT, command.processedAt)
                    .set(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.UPDATED_AT, command.processedAt)
                    .onDuplicateKeyIgnore()
            }
        executeIdempotentBatch(failureQueries, "source failure")

        val linkedCounts =
            if (targetIds.isEmpty()) {
                emptyMap()
            } else {
                dsl
                    .select(
                        BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID,
                        org.jooq.impl.DSL
                            .count(),
                    ).from(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS)
                    .where(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID.`in`(targetIds))
                    .groupBy(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID)
                    .fetchMap(
                        BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID,
                        org.jooq.impl.DSL
                            .count(),
                    )
            }
        val receivedTargetIds = mutableListOf<Long>()
        val rowTargetIds = sortedRows.mapTo(mutableSetOf()) { it.targetId }
        targets.forEach { (targetId, target) ->
            if (target.outcome != BidNoticePurchaseItemTargetOutcome.PENDING.name) return@forEach
            val shouldResolve =
                if (source.queryType == NaraBidNoticeQueryType.REGISTERED_AT.name) {
                    targetId in rowTargetIds
                } else {
                    val expected = target.expectedDirectPayloadCount ?: persistenceError("단건 target의 expectedDirectPayloadCount가 없습니다.")
                    val linkedCount = linkedCounts[targetId] ?: 0
                    linkedCount == expected
                }
            if (shouldResolve) {
                receivedTargetIds += targetId
            }
        }
        val outcomeQueries =
            receivedTargetIds.sorted().map { targetId ->
                dsl
                    .update(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                    .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME, BidNoticePurchaseItemTargetOutcome.SOURCE_RECEIVED.name)
                    .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.RESOLVED_AT, command.processedAt)
                    .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.UPDATED_AT, command.processedAt)
                    .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.eq(targetId))
                    .and(
                        BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME.eq(
                            BidNoticePurchaseItemTargetOutcome.PENDING.name,
                        ),
                    )
            }
        executeExactBatch(outcomeQueries, "target SOURCE_RECEIVED 전이")
        return PurchaseItemFinalizeResult(command.rows.size, command.failures.size, command.excludedItemCount)
    }

    private fun executeIdempotentBatch(
        queries: List<Query>,
        label: String,
    ) {
        if (queries.isEmpty()) return
        val counts = dsl.batch(queries).execute()
        if (counts.size != queries.size || counts.any { it !in 0..1 }) {
            persistenceError("$label batch 결과를 해석할 수 없습니다. counts=${counts.contentToString()}")
        }
    }

    private fun executeExactBatch(
        queries: List<Query>,
        label: String,
    ) {
        if (queries.isEmpty()) return
        val counts = dsl.batch(queries).execute()
        if (counts.size != queries.size || counts.any { it != 1 }) {
            persistenceError("$label batch affected-row가 일치하지 않습니다. counts=${counts.contentToString()}")
        }
    }

    private fun <T> ensureUniqueKeys(
        keys: List<T>,
        label: String,
    ) {
        if (keys.distinct().size != keys.size) persistenceError("$label key가 중복되었습니다.")
    }

    private fun BidNoticePurchaseItemSourcePayloadsRecord.toRecord() =
        PurchaseItemSourcePayloadRecord(
            id = required(id, "원문 ID가 없습니다."),
            processingJobId = required(processingJobId, "Job ID가 없습니다."),
            requestKey = required(requestKey, "requestKey가 없습니다."),
            source = required(source, "source가 없습니다."),
            sourceOperation = required(sourceOperation, "operation이 없습니다."),
            collectionMode = required(collectionMode, "수집 모드가 없습니다."),
            requestParams = requestParams.toJsonNode("요청 파라미터가 없습니다."),
            payloadJson = payloadJson.toJsonNode("원문 JSON이 없습니다."),
            fetchedAt = required(fetchedAt, "수집 시각이 없습니다."),
            collectionRunId = required(collectionRunId, "Run ID가 없습니다."),
            businessType = enumValue(businessType, "업무 유형"),
            queryType = enumValue(queryType, "조회 유형"),
            pageNo = required(pageNo, "pageNo가 없습니다."),
            collectionTargetId = collectionTargetId,
            targetPageCount = targetPageCount,
            itemCount = required(itemCount, "itemCount가 없습니다."),
            manualCollectionRequestId = manualCollectionRequestId,
        )

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        label: String,
    ): T =
        try {
            enumValueOf(required(value, "$label 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("지원하지 않는 $label 값입니다. value=$value")
        }

    private fun JSONB?.toJsonNode(message: String): JsonNode =
        try {
            jsonMapper.readTree(this?.data() ?: persistenceError(message))
        } catch (_: JacksonException) {
            persistenceError("저장된 구매품목 JSON이 올바르지 않습니다.")
        }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
