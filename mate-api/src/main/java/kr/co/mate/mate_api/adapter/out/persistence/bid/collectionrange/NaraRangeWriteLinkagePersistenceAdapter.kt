package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeJobRoutingFacts
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeJobWriteLink
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRunWriteLink
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteLinkagePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteTransactionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_ATTEMPTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.Connection
import java.time.OffsetDateTime

/** 단건 연결만 제한 조회한다. 다른 포트·정책·Clock이나 job row 잠금을 호출하지 않는다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class NaraRangeWriteLinkagePersistenceAdapter(
    private val dsl: DSLContext,
) : NaraRangeWriteLinkagePort {
    override fun findJobRouting(jobId: Long): NaraRangeJobRoutingFacts? {
        val j = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
        val typeName =
            dsl
                .select(j.PAYLOAD_TYPE)
                .from(j)
                .where(j.ID.eq(jobId))
                .fetchOne(j.PAYLOAD_TYPE) ?: return null
        val type = storedEnum<NaraSourcePayloadType>(typeName)
        if (type == NaraSourcePayloadType.INDUSTRY_MASTER) return industryRouting(jobId)
        if (type != NaraSourcePayloadType.BID_NOTICE_LIST) return detailRouting(jobId, type)
        val r = BID_NOTICE_SOURCE_PAYLOADS
        val rows =
            dsl
                .select(
                    j.ID,
                    j.COLLECTION_RUN_ID,
                    j.PAYLOAD_TYPE,
                    j.COLLECTION_OPERATION,
                    r.ID,
                    r.COLLECTION_RUN_ID,
                    r.COLLECTION_OPERATION,
                    r.DELETED_AT,
                ).from(j)
                .leftJoin(r)
                .on(r.PROCESSING_JOB_ID.eq(j.ID))
                .where(j.ID.eq(jobId))
                .and(j.DELETED_AT.isNull)
                .limit(2)
                .fetch()
        if (rows.isEmpty()) return null
        if (rows.size != 1) invalid()
        val row = rows.single()
        return NaraRangeJobRoutingFacts(
            jobId,
            row[j.COLLECTION_RUN_ID],
            storedEnum(row[j.PAYLOAD_TYPE]),
            row[j.COLLECTION_OPERATION]?.let { storedEnum<NaraCollectionRunOperation>(it) },
            row[r.ID],
            row[r.COLLECTION_RUN_ID],
            row[r.COLLECTION_OPERATION],
            row[r.DELETED_AT] != null,
        )
    }

    override fun transactionMode(): NaraRangeWriteTransactionMode =
        dsl.connectionResult {
            NaraRangeWriteTransactionMode(it.transactionIsolation == Connection.TRANSACTION_READ_COMMITTED, it.isReadOnly, it.autoCommit)
        }

    override fun findRunLink(runId: Long): NaraRangeRunWriteLink? {
        val r = NARA_COLLECTION_RUNS
        val a = NARA_RANGE_COLLECTION_ATTEMPTS
        val o = NARA_COLLECTION_RUN_OPERATIONS
        val sameBoundKey = r.COLLECTION_RUN_KEY.eq(a.COLLECTION_RUN_KEY).`as`("same_bound_key")
        val rows =
            dsl
                .select(
                    r.ID,
                    r.COLLECTION_RUN_KEY,
                    r.WINDOW_START,
                    r.WINDOW_END,
                    r.STATUS,
                    r.DELETED_AT,
                    a.ID,
                    a.TARGET_ID,
                    sameBoundKey,
                    o.STATUS,
                    o.DELETED_AT,
                ).from(r)
                .leftJoin(a)
                .on(a.COLLECTION_RUN_ID.eq(r.ID))
                .leftJoin(o)
                .on(o.COLLECTION_RUN_ID.eq(r.ID).and(o.OPERATION.eq("BID_NOTICE_LIST")))
                .where(r.ID.eq(runId))
                .limit(2)
                .fetch()
        if (rows.isEmpty()) return null
        if (rows.size != 1) invalid()
        val row = rows.single()
        if (row[r.DELETED_AT] != null || row[o.DELETED_AT] != null) invalid()
        // run 측 key 변조도 최초 attempt의 generated key와 SQL에서 대조한다. key 자체는 결과로 전달하지 않는다.
        if (row[a.ID] != null && row[sameBoundKey] != true) invalid()
        val runStatus = storedEnum<NaraCollectionRunStatus>(row[r.STATUS])
        return NaraRangeRunWriteLink(
            runId,
            row[a.ID],
            row[a.TARGET_ID],
            row[r.COLLECTION_RUN_KEY]?.startsWith("mate-range-attempt:") ?: invalid(),
            row[r.WINDOW_START]?.toInstant(),
            row[r.WINDOW_END]?.toInstant(),
            row[o.STATUS]?.let { storedEnum<NaraCollectionRunOperationStatus>(it) },
            runStatus,
        )
    }

    override fun findJobLink(jobId: Long): NaraRangeJobWriteLink? {
        val j = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
        val typeName =
            dsl
                .select(j.PAYLOAD_TYPE)
                .from(j)
                .where(j.ID.eq(jobId))
                .fetchOne(j.PAYLOAD_TYPE) ?: return null
        val typeSelected = storedEnum<NaraSourcePayloadType>(typeName)
        if (typeSelected == NaraSourcePayloadType.INDUSTRY_MASTER) {
            val route = industryRouting(jobId) ?: return null
            val row = dsl.selectFrom(j).where(j.ID.eq(jobId)).fetchOne() ?: invalid()
            return NaraRangeJobWriteLink(
                jobId,
                null,
                typeSelected,
                null,
                route.sourcePayloadId,
                null,
                null,
                row.pageNo,
                row.itemCount ?: invalid(),
            )
        }
        if (typeSelected != NaraSourcePayloadType.BID_NOTICE_LIST) return detailJob(jobId, typeSelected)
        val r = BID_NOTICE_SOURCE_PAYLOADS
        val rows =
            dsl
                .select(
                    j.ID,
                    j.COLLECTION_RUN_ID,
                    j.PAYLOAD_TYPE,
                    j.COLLECTION_OPERATION,
                    j.DELETED_AT,
                    j.STATUS,
                    j.BUSINESS_TYPE,
                    j.QUERY_TYPE,
                    j.PAGE_NO,
                    j.ITEM_COUNT,
                    r.ID,
                    r.COLLECTION_RUN_ID,
                    r.COLLECTION_OPERATION,
                    r.OPERATION,
                    r.ITEM_COUNT,
                    r.DELETED_AT,
                ).from(j)
                .leftJoin(r)
                .on(r.PROCESSING_JOB_ID.eq(j.ID))
                .where(j.ID.eq(jobId))
                .limit(2)
                .fetch()
        if (rows.isEmpty()) return null
        if (rows.size != 1) invalid()
        val row = rows.single()
        if (row[j.DELETED_AT] != null || row[r.DELETED_AT] != null) invalid()
        val type = storedEnum<NaraSourcePayloadType>(row[j.PAYLOAD_TYPE])
        storedEnum<NaraSourcePayloadJobStatus>(row[j.STATUS])
        val operation = row[j.COLLECTION_OPERATION]?.let { storedEnum<NaraCollectionRunOperation>(it) }
        val list = type == NaraSourcePayloadType.BID_NOTICE_LIST
        if (list != (row[r.ID] != null)) invalid()
        if (operation == NaraCollectionRunOperation.BID_NOTICE_LIST && !list) invalid()
        val source = if (list) storedEnum<NaraSourceOperation>(row[r.OPERATION]) else null
        if (list &&
            (
                row[j.COLLECTION_RUN_ID] != row[r.COLLECTION_RUN_ID] ||
                    row[j.COLLECTION_OPERATION] != row[r.COLLECTION_OPERATION] ||
                    row[j.ITEM_COUNT] != row[r.ITEM_COUNT] ||
                    row[j.BUSINESS_TYPE] != source!!.bidType.name
            )
        ) {
            invalid()
        }
        return NaraRangeJobWriteLink(
            jobId,
            row[j.COLLECTION_RUN_ID],
            type,
            operation,
            row[r.ID],
            source,
            row[j.QUERY_TYPE]?.let { storedEnum<NaraBidNoticeQueryType>(it) },
            row[j.PAGE_NO],
            row[j.ITEM_COUNT] ?: invalid(),
        )
    }

    /** 업종은 공고 run으로 가장하지 않고 전용 link와 current 원문 소속을 직접 대조한다. */
    private fun industryRouting(jobId: Long): NaraRangeJobRoutingFacts? {
        val row =
            dsl.fetchOne(
                """SELECT j.payload_type,j.collection_run_id,j.collection_operation,j.business_type,j.query_type,j.deleted_at,j.item_count,
                r.id AS payload_id,r.current_processing_job_id,r.item_count AS raw_count
                FROM nara_source_payload_processing_jobs j
                LEFT JOIN industry_source_payload_job_links l ON l.processing_job_id=j.id
                LEFT JOIN industry_source_payloads r ON r.id=l.source_payload_id WHERE j.id=?""",
                jobId,
            ) ?: return null
        if (row.get("payload_type", String::class.java) != "INDUSTRY_MASTER" ||
            listOf("collection_run_id", "collection_operation", "business_type", "query_type", "deleted_at").any { row.get(it) != null } ||
            row.get("payload_id") == null ||
            row.get("current_processing_job_id", Long::class.javaObjectType) != jobId ||
            row.get("item_count", Int::class.javaObjectType) != row.get("raw_count", Int::class.javaObjectType)
        ) {
            invalid()
        }
        return NaraRangeJobRoutingFacts(
            jobId,
            null,
            NaraSourcePayloadType.INDUSTRY_MASTER,
            null,
            row.get("payload_id", Long::class.javaObjectType),
            null,
            null,
            false,
        )
    }

    /** 상세 전용 물리 원문을 읽으며 요청 문자열로 테이블을 선택하지 않는다. null 숫자는 boxed 형식 그대로 보존한다. */
    private fun detailRaw(
        jobId: Long,
        type: NaraSourcePayloadType,
    ): RawLink? {
        val name =
            when (type) {
                NaraSourcePayloadType.LICENSE_LIMIT -> "bid_notice_license_limit_source_payloads"
                NaraSourcePayloadType.PARTICIPATION_REGION -> "bid_notice_participation_region_source_payloads"
                NaraSourcePayloadType.BASE_AMOUNT -> "bid_notice_base_amount_source_payloads"
                NaraSourcePayloadType.PURCHASE_ITEM -> "bid_notice_purchase_item_source_payloads"
                NaraSourcePayloadType.BID_RESULT -> "bid_notice_result_source_payloads"
                NaraSourcePayloadType.BID_NOTICE_LIST, NaraSourcePayloadType.INDUSTRY_MASTER -> invalid()
            }
        val id = DSL.field(DSL.name(name, "id"), Long::class.javaObjectType)
        val job = DSL.field(DSL.name(name, "processing_job_id"), Long::class.javaObjectType)
        val run = DSL.field(DSL.name(name, "collection_run_id"), Long::class.javaObjectType)
        val operation = DSL.field(DSL.name(name, "collection_operation"), String::class.java)
        val items = DSL.field(DSL.name(name, "item_count"), Int::class.javaObjectType)
        val deleted = DSL.field(DSL.name(name, "deleted_at"), OffsetDateTime::class.java)
        val rows =
            dsl
                .select(id, run, operation, items, deleted)
                .from(DSL.table(DSL.name(name)))
                .where(job.eq(jobId))
                .limit(2)
                .fetch()
        if (rows.size > 1) invalid()
        return rows.singleOrNull()?.let {
            RawLink(
                it[id] ?: invalid(),
                it[run],
                it[operation],
                it[items] ?: invalid(),
                it[deleted] != null,
            )
        }
    }

    /** legacy도 실제 상세 원문 소속만 제공한다. 없음·삭제의 최종 처리는 기존 handler와 bound 분류 경계가 구분한다. */
    private fun detailRouting(
        jobId: Long,
        type: NaraSourcePayloadType,
    ): NaraRangeJobRoutingFacts? {
        val j = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
        val row =
            dsl
                .selectFrom(j)
                .where(j.ID.eq(jobId))
                .and(j.DELETED_AT.isNull)
                .fetchOne() ?: return null
        if (storedEnum<NaraSourcePayloadType>(row.payloadType) != type) invalid()
        val raw = detailRaw(jobId, type)
        return NaraRangeJobRoutingFacts(
            jobId,
            row.collectionRunId,
            type,
            row.collectionOperation?.let { storedEnum<NaraCollectionRunOperation>(it) },
            raw?.id,
            raw?.runId,
            raw?.operation,
            raw?.deleted == true,
        )
    }

    /** bound 상세의 결과 쓰기에서는 원문과 job의 종류·실행·행 수 일치를 다시 검산한다. */
    private fun detailJob(
        jobId: Long,
        type: NaraSourcePayloadType,
    ): NaraRangeJobWriteLink? {
        val j = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
        val row = dsl.selectFrom(j).where(j.ID.eq(jobId)).fetchOne() ?: return null
        val raw = detailRaw(jobId, type) ?: invalid()
        if (row.deletedAt != null ||
            raw.deleted ||
            storedEnum<NaraSourcePayloadType>(row.payloadType) != type ||
            row.collectionOperation != type.name ||
            raw.operation != row.collectionOperation ||
            raw.runId != row.collectionRunId ||
            raw.itemCount != row.itemCount
        ) {
            invalid()
        }
        storedEnum<NaraSourcePayloadJobStatus>(row.status)
        return NaraRangeJobWriteLink(
            jobId,
            row.collectionRunId,
            type,
            storedEnum<NaraCollectionRunOperation>(row.collectionOperation),
            raw.id,
            null,
            row.queryType?.let { storedEnum<NaraBidNoticeQueryType>(it) },
            row.pageNo,
            row.itemCount ?: invalid(),
        )
    }

    /** 원문 본문 없이 동일 처리 job의 물리 소속을 검산할 최소 값이다. */
    private data class RawLink(
        val id: Long,
        val runId: Long?,
        val operation: String?,
        val itemCount: Int,
        val deleted: Boolean,
    )

    /** 저장 enum 손상을 내부 valueOf 예외나 정상 legacy로 바꾸지 않는다. */
    private inline fun <reified T : Enum<T>> storedEnum(value: String?): T =
        try {
            enumValueOf<T>(value ?: invalid())
        } catch (_: IllegalArgumentException) {
            invalid()
        }

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
}
