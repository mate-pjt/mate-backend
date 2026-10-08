package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkResult
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadSavedCounts
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** 시도 소속과 고정 key는 DB unique/FK로 지킨다. 성과는 nullable 그대로 보존한다. */
@Repository
class IndustrySourcePayloadJobLinkPersistenceAdapter(
    dsl: DSLContext,
) : IndustrySourcePayloadJobLinkPort {
    private val dsl = dsl.privateIndustryContext()

    override fun findByJobId(jobId: Long): IndustrySourcePayloadJobLinkResult? =
        dsl.fetchOne("SELECT * FROM industry_source_payload_job_links WHERE processing_job_id = ?", jobId)?.toResult()

    override fun findByReprocessKey(
        payloadId: Long,
        key: UUID,
    ): IndustrySourcePayloadJobLinkResult? =
        dsl
            .fetchOne(
                "SELECT * FROM industry_source_payload_job_links WHERE source_payload_id = ? AND reprocess_key = ?",
                payloadId,
                key,
            )?.toResult()

    override fun findAttemptStatus(jobId: Long): String? =
        dsl.fetchOne("SELECT status FROM nara_source_payload_processing_jobs WHERE id=?", jobId)?.get("status", String::class.java)

    override fun insert(command: IndustrySourcePayloadJobLinkResult) {
        dsl.execute(
            """INSERT INTO industry_source_payload_job_links
                (processing_job_id,source_payload_id,prior_processing_job_id,origin,reprocess_key,parser_contract_version,created_at)
                VALUES (?,?,?,?,?::uuid,?,?::timestamptz)""",
            command.processingJobId,
            command.sourcePayloadId,
            command.priorProcessingJobId,
            command.origin,
            command.reprocessKey,
            command.parserContractVersion,
            command.createdAt,
        )
    }

    override fun saveResult(
        jobId: Long,
        result: IndustrySourcePayloadSavedCounts,
    ) {
        val changed =
            dsl.execute(
                """UPDATE industry_source_payload_job_links SET saved_master_item_count=?,deferred_relation_item_count=?,
                inserted_master_count=?,updated_master_count=?,skipped_deleted_master_count=?,skipped_stale_master_count=?
                WHERE processing_job_id=? AND saved_master_item_count IS NULL""",
                result.savedMasterItemCount,
                result.deferredRelationItemCount,
                result.insertedMasterCount,
                result.updatedMasterCount,
                result.skippedDeletedMasterCount,
                result.skippedStaleMasterCount,
                jobId,
            )
        if (changed != 1) throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
    }

    override fun isLegacyUnapplied(payloadId: Long): Boolean =
        dsl
            .fetchOne(
                """SELECT ? > pre_marker_payload_id_cutoff
                AND NOT EXISTS (SELECT 1 FROM industry_inclusion_relations WHERE source_payload_id=?)
                AND NOT EXISTS (SELECT 1 FROM industry_inclusion_relation_sync_versions WHERE source_payload_id=?) AS safe
                FROM industry_inclusion_relation_sync_state WHERE singleton_id=1""",
                payloadId,
                payloadId,
                payloadId,
            )?.get("safe", Boolean::class.javaObjectType) == true

    /** 하나라도 미상이면 전부 미상인 DB 제약에 맞춰 null을 0으로 변환하지 않는다. */
    private fun Record.toResult(): IndustrySourcePayloadJobLinkResult =
        IndustrySourcePayloadJobLinkResult(
            get("processing_job_id", Long::class.javaObjectType)!!,
            get("source_payload_id", Long::class.javaObjectType)!!,
            get("prior_processing_job_id", Long::class.javaObjectType),
            get("origin", String::class.java)!!,
            get("reprocess_key", UUID::class.java),
            get("parser_contract_version", String::class.java)!!,
            get("created_at", OffsetDateTime::class.java)!!,
            industrySavedCounts(),
        )
}

/** 같은 조회 snapshot에 포함된 성과를 읽으며, legacy 미상 값은 null로 보존한다. */
internal fun Record.industrySavedCounts(): IndustrySourcePayloadSavedCounts? =
    get("saved_master_item_count", Int::class.javaObjectType)?.let {
        IndustrySourcePayloadSavedCounts(
            it,
            get("deferred_relation_item_count", Int::class.javaObjectType)!!,
            get("inserted_master_count", Int::class.javaObjectType)!!,
            get("updated_master_count", Int::class.javaObjectType)!!,
            get("skipped_deleted_master_count", Int::class.javaObjectType)!!,
            get("skipped_stale_master_count", Int::class.javaObjectType)!!,
        )
    }
