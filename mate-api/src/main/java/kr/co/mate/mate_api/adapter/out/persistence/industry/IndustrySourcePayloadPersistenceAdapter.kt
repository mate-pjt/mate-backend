package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.result.IndustrySourcePayloadResult
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

/** 불변 원문과 current pointer를 저장한다. SQL 매개변수는 모두 bind하고 상태는 Job을 join해 읽는다. */
@Repository
class IndustrySourcePayloadPersistenceAdapter(
    dsl: DSLContext,
) : IndustrySourcePayloadPort {
    private val dsl = dsl.privateIndustryContext()

    private val mapper = JsonMapper.builder().build()

    override fun insertIfAbsent(command: IndustrySourcePayloadInsertCommand): IndustrySourcePayloadResult {
        val inserted =
            dsl.fetchOne(
                """
                INSERT INTO industry_source_payloads
                    (source,operation,request_key,request_params,payload_json,fetched_at,
                     item_count,current_processing_job_id,created_at,updated_at,sync_run_id,page_no,content_hash)
                VALUES (?,?,?,?::jsonb,?::jsonb,?::timestamptz,?,?,?::timestamptz,?::timestamptz,?,?,?)
                ON CONFLICT (request_key) DO NOTHING RETURNING id
                """.trimIndent(),
                command.source,
                command.operation,
                command.requestKey,
                command.requestParams.toString(),
                command.payloadJson.toString(),
                command.fetchedAt,
                command.itemCount,
                command.processingJobId,
                command.savedAt,
                command.savedAt,
                command.syncRunId,
                command.pageNo,
                command.contentHash,
            )
        return (
            inserted?.get("id", Long::class.javaObjectType)?.let { findById(it) }
                ?: findByRequestKey(command.requestKey)?.copy(duplicate = true)
        ) ?: invalid()
    }

    override fun findByRequestKey(requestKey: String): IndustrySourcePayloadResult? =
        dsl.fetchOne("$SELECT WHERE r.request_key = ?", requestKey)?.toResult()

    override fun findById(
        id: Long,
        forUpdate: Boolean,
    ): IndustrySourcePayloadResult? = dsl.fetchOne("$SELECT WHERE r.id = ?" + if (forUpdate) " FOR UPDATE OF r" else "", id)?.toResult()

    override fun changeCurrentJob(
        id: Long,
        expectedJobId: Long,
        newJobId: Long,
    ): Boolean =
        dsl.execute(
            "UPDATE industry_source_payloads SET current_processing_job_id = ? WHERE id = ? AND current_processing_job_id = ?",
            newJobId,
            id,
            expectedJobId,
        ) == 1

    /** Job의 진행 상태만 ingest용 접수 상태로 축약한다. 저장된 오류 자유문은 application에도 전달하지 않는다. */
    private fun Record.toResult(): IndustrySourcePayloadResult {
        val state = NaraSourcePayloadJobStatus.valueOf(get("status", String::class.java) ?: invalid())
        return IndustrySourcePayloadResult(
            id = get("id", Long::class.javaObjectType) ?: invalid(),
            requestKey = get("request_key", String::class.java) ?: invalid(),
            requestParams = mapper.readTree(get("request_params", String::class.java) ?: invalid()),
            payloadJson = mapper.readTree(get("payload_json", String::class.java) ?: invalid()),
            fetchedAt = get("fetched_at", OffsetDateTime::class.java) ?: invalid(),
            status =
                when (state) {
                    NaraSourcePayloadJobStatus.PROCESSED -> IndustrySourcePayloadStatus.PROCESSED
                    NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED -> IndustrySourcePayloadStatus.PARTIALLY_PROCESSED
                    NaraSourcePayloadJobStatus.FAILED -> IndustrySourcePayloadStatus.FAILED
                    else -> IndustrySourcePayloadStatus.RECEIVED
                },
            itemCount = get("item_count", Int::class.javaObjectType) ?: invalid(),
            processedItemCount = get("succeeded_item_count", Int::class.javaObjectType) ?: invalid(),
            failedItemCount = get("failed_item_count", Int::class.javaObjectType) ?: invalid(),
            errorMessage = null,
            duplicate = false,
            processingJobId = get("current_processing_job_id", Long::class.javaObjectType) ?: invalid(),
            source = get("source", String::class.java) ?: invalid(),
            operation = get("operation", String::class.java) ?: invalid(),
            jobStatus = state,
            syncRunId = get("sync_run_id", Long::class.javaObjectType),
            pageNo = get("page_no", Int::class.javaObjectType),
            contentHash = get("content_hash", String::class.java),
            publishedProcessingJobId = get("published_processing_job_id", Long::class.javaObjectType),
            savedCounts = industrySavedCounts(),
        )
    }

    private fun invalid(): Nothing = throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)

    private companion object {
        const val SELECT =
            "SELECT r.*,j.status,j.succeeded_item_count,j.failed_item_count," +
                "l.saved_master_item_count,l.deferred_relation_item_count,l.inserted_master_count,l.updated_master_count," +
                "l.skipped_deleted_master_count,l.skipped_stale_master_count " +
                "FROM industry_source_payloads r " +
                "JOIN nara_source_payload_processing_jobs j ON j.id=r.current_processing_job_id " +
                "LEFT JOIN industry_source_payload_job_links l ON l.processing_job_id=j.id"
    }
}
