package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.admintrace.AdminBidNoticeSourceTraceQueryBranch
import kr.co.mate.mate_api.adapter.out.persistence.bid.admintrace.AdminBidNoticeTraceFields
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeSourceTraceQueryPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.query.AdminBidNoticeSourceTracePageQuery
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeSourceTracePageReadModel
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeSourceTraceReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.Select
import org.jooq.Table
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** operation별 trace query를 union하고 안정 정렬된 bounded page로 반환한다. */
@Repository
internal class AdminBidNoticeSourceTracePersistenceAdapter(
    private val dsl: DSLContext,
    private val branches: List<AdminBidNoticeSourceTraceQueryBranch>,
) : AdminBidNoticeSourceTraceQueryPort {
    override fun findPage(query: AdminBidNoticeSourceTracePageQuery): AdminBidNoticeSourceTracePageReadModel {
        val traceTable = unionTable(query.bidNoticeId)
        val updatedAt = requiredField(traceTable, AdminBidNoticeTraceFields.UPDATED_AT, OffsetDateTime::class.java)
        val processingJobId = requiredField(traceTable, AdminBidNoticeTraceFields.PROCESSING_JOB_ID, Long::class.java)
        val totalElements =
            dsl.selectCount().from(traceTable).fetchOne(0, Long::class.java)
                ?: consistencyError("source trace count가 없습니다.")
        val items =
            dsl
                .selectFrom(traceTable)
                .orderBy(updatedAt.desc(), processingJobId.desc())
                .limit(query.size)
                .offset(query.offset)
                .fetch(::toReadModel)
        return AdminBidNoticeSourceTracePageReadModel(items, query.page, query.size, totalElements)
    }

    @Suppress("UNCHECKED_CAST")
    private fun unionTable(bidNoticeId: Long): Table<out Record> {
        val selects = branches.map { it.select(bidNoticeId) as Select<Record> }
        var union = selects.first()
        selects.drop(1).forEach { union = union.unionAll(it) }
        return union.asTable("admin_bid_notice_source_traces")
    }

    private fun toReadModel(record: Record): AdminBidNoticeSourceTraceReadModel {
        val operation =
            enumValue<NaraCollectionRunOperation>(
                requiredValue(record, AdminBidNoticeTraceFields.OPERATION, String::class.java),
            )
        val collectionRunId = requiredValue(record, AdminBidNoticeTraceFields.COLLECTION_RUN_ID, Long::class.java)
        val payloadCollectionRunId =
            requiredValue(record, AdminBidNoticeTraceFields.PAYLOAD_COLLECTION_RUN_ID, Long::class.java)
        val payloadOperation =
            enumValue<NaraCollectionRunOperation>(
                requiredValue(record, AdminBidNoticeTraceFields.PAYLOAD_OPERATION, String::class.java),
            )
        val jobOperation =
            enumValue<NaraCollectionRunOperation>(
                requiredValue(record, AdminBidNoticeTraceFields.JOB_OPERATION, String::class.java),
            )
        if (collectionRunId != payloadCollectionRunId || operation != payloadOperation || operation != jobOperation) {
            consistencyError(
                "source trace Run 또는 operation 문맥이 일치하지 않습니다. " +
                    "operation=$operation, payloadOperation=$payloadOperation, jobOperation=$jobOperation, " +
                    "collectionRunId=$collectionRunId, payloadCollectionRunId=$payloadCollectionRunId",
            )
        }
        val itemCount = requiredValue(record, AdminBidNoticeTraceFields.ITEM_COUNT, Int::class.java)
        val succeededCount = requiredValue(record, AdminBidNoticeTraceFields.SUCCEEDED_COUNT, Int::class.java)
        val failedCount = requiredValue(record, AdminBidNoticeTraceFields.FAILED_COUNT, Int::class.java)
        val excludedCount = requiredValue(record, AdminBidNoticeTraceFields.EXCLUDED_COUNT, Int::class.java)
        if (listOf(itemCount, succeededCount, failedCount, excludedCount).any { it < 0 } ||
            succeededCount.toLong() + failedCount + excludedCount > itemCount.toLong()
        ) {
            consistencyError("source trace item count가 모순됩니다.")
        }
        return AdminBidNoticeSourceTraceReadModel(
            operation = operation,
            sourceEndpoint = requiredValue(record, AdminBidNoticeTraceFields.SOURCE_ENDPOINT, String::class.java),
            requestKey = requiredValue(record, AdminBidNoticeTraceFields.REQUEST_KEY, String::class.java),
            sourcePayloadId = requiredValue(record, AdminBidNoticeTraceFields.SOURCE_PAYLOAD_ID, Long::class.java),
            processingJobId = requiredValue(record, AdminBidNoticeTraceFields.PROCESSING_JOB_ID, Long::class.java),
            collectionRunId = collectionRunId,
            jobStatus = enumValue(requiredValue(record, AdminBidNoticeTraceFields.JOB_STATUS, String::class.java)),
            processingAttemptCount = requiredValue(record, AdminBidNoticeTraceFields.ATTEMPT_COUNT, Int::class.java),
            itemCount = itemCount,
            succeededItemCount = succeededCount,
            failedItemCount = failedCount,
            excludedItemCount = excludedCount,
            fetchedAt = requiredValue(record, AdminBidNoticeTraceFields.FETCHED_AT, OffsetDateTime::class.java),
            updatedAt = requiredValue(record, AdminBidNoticeTraceFields.UPDATED_AT, OffsetDateTime::class.java),
        )
    }

    private fun <T : Any> requiredValue(
        record: Record,
        fieldName: String,
        type: Class<T>,
    ): T = record.get(fieldName, type) ?: consistencyError("source trace 필드가 없습니다. field=$fieldName")

    private fun <T : Any> requiredField(
        table: Table<out Record>,
        fieldName: String,
        type: Class<T>,
    ) = table.field(fieldName, type) ?: consistencyError("source trace query 필드가 없습니다. field=$fieldName")

    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        enumValues<T>().firstOrNull { it.name == value }
            ?: consistencyError("source trace enum 값이 올바르지 않습니다. value=$value")

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
