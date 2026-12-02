package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncPageRecord
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunRecord
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunSnapshot
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncValidation
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.OffsetDateTime

/** run 행 잠금과 단일 snapshot 집계를 담당한다. 문자열·시각은 모두 bind하며 원문 로그는 차단한다. */
@Repository
class IndustryMasterSyncRunPersistenceAdapter(
    dsl: DSLContext,
) : IndustryMasterSyncRunPort {
    private val dsl = dsl.privateIndustryContext()
    private val mapper =
        JsonMapper
            .builder()
            .build()

    override fun lockPublicationGuard() {
        if (dsl.fetchOne("SELECT singleton_id FROM industry_inclusion_relation_sync_state WHERE singleton_id=1 FOR UPDATE") ==
            null
        ) {
            invalid()
        }
    }

    override fun latestAppliedRunId(): Long? {
        val rows =
            dsl.fetch(
                """SELECT r.id FROM industry_master_sync_runs r WHERE r.status IN ('APPLIED','PARTIALLY_APPLIED')
            AND NOT EXISTS (SELECT 1 FROM industry_master_sync_runs n WHERE n.previous_applied_run_id=r.id AND n.status IN ('APPLIED','PARTIALLY_APPLIED')) LIMIT 2""",
            )
        if (rows.size > 1) invalid()
        return rows.singleOrNull()?.get("id", Long::class.javaObjectType)
    }

    override fun findByProducerKey(key: String): IndustryMasterSyncRunRecord? =
        dsl.fetchOne("SELECT * FROM industry_master_sync_runs WHERE producer_run_key=?", key)?.toRun()

    override fun findById(
        id: Long,
        forUpdate: Boolean,
    ): IndustryMasterSyncRunRecord? =
        dsl.fetchOne("SELECT * FROM industry_master_sync_runs WHERE id=?" + if (forUpdate) " FOR UPDATE" else "", id)?.toRun()

    override fun insert(
        key: String,
        rows: Int,
        previousAppliedRunId: Long?,
        at: OffsetDateTime,
    ): IndustryMasterSyncRunRecord =
        dsl
            .fetchOne(
                """INSERT INTO industry_master_sync_runs
            (producer_run_key,scope,first_page_no,num_of_rows,source,operation,request_params,previous_applied_run_id,created_at,updated_at)
            VALUES (?,'FULL',1,?,'NARA','getIndstrytyBaseLawrgltInfoList','{"type":"json"}'::jsonb,?,?::timestamptz,?::timestamptz)
            RETURNING *""",
                key,
                rows,
                previousAppliedRunId,
                at,
                at,
            )?.toRun() ?: invalid()

    override fun setMetadata(
        id: Long,
        total: Int,
        pages: Int,
        at: OffsetDateTime,
    ) {
        if (dsl.execute(
                """UPDATE industry_master_sync_runs SET total_count=?,expected_page_count=?,updated_at=?::timestamptz
            WHERE id=? AND total_count IS NULL""",
                total,
                pages,
                at,
                id,
            ) != 1
        ) {
            invalid()
        }
    }

    override fun snapshot(id: Long): IndustryMasterSyncRunSnapshot? {
        val row =
            dsl.fetchOne(
                """
                SELECT r.*,c.payload_count,c.pending_count,c.processed_count,c.partial_count,c.failed_count,h.revision
                FROM industry_master_sync_runs r
                CROSS JOIN LATERAL (
                    SELECT count(*) AS payload_count,
                        count(*) FILTER (WHERE j.status IN ('RECEIVED','PROCESSING','RETRY_WAIT')) AS pending_count,
                        count(*) FILTER (WHERE j.status='PROCESSED') AS processed_count,
                        count(*) FILTER (WHERE j.status='PARTIALLY_PROCESSED') AS partial_count,
                        count(*) FILTER (WHERE j.status='FAILED') AS failed_count
                    FROM industry_source_payloads p JOIN nara_source_payload_processing_jobs j ON j.id=p.current_processing_job_id
                    WHERE p.sync_run_id=r.id
                ) c
                CROSS JOIN LATERAL (
                    SELECT COALESCE(sum(1::numeric+4::numeric*j.processing_attempt_count+
                        CASE j.status WHEN 'RECEIVED' THEN 0 WHEN 'PROCESSING' THEN 1 WHEN 'RETRY_WAIT' THEN 2 ELSE 3 END),0) AS revision
                    FROM industry_source_payloads p JOIN industry_source_payload_job_links l ON l.source_payload_id=p.id
                    JOIN nara_source_payload_processing_jobs j ON j.id=l.processing_job_id WHERE p.sync_run_id=r.id
                ) h WHERE r.id=?
                """.trimIndent(),
                id,
            ) ?: return null
        // SUM은 numeric으로 계산해 SQL bigint 중간 overflow도 피하고 마지막에 정확한 Long만 허용한다.
        val revision =
            try {
                row.get("revision", BigDecimal::class.java)!!.longValueExact()
            } catch (_: ArithmeticException) {
                invalid()
            }

        fun count(name: String): Int =
            try {
                Math.toIntExact(row.get(name, Long::class.javaObjectType)!!)
            } catch (_: ArithmeticException) {
                invalid()
            }
        return IndustryMasterSyncRunSnapshot(
            row.toRun(),
            revision,
            count("payload_count"),
            count("pending_count"),
            count("processed_count"),
            count("partial_count"),
            count("failed_count"),
        )
    }

    override fun pages(
        id: Long,
        forUpdate: Boolean,
    ): List<IndustryMasterSyncPageRecord> =
        dsl
            .fetch(
                """SELECT p.*,j.status,l.parser_contract_version FROM industry_source_payloads p
            JOIN nara_source_payload_processing_jobs j ON j.id=p.current_processing_job_id
            JOIN industry_source_payload_job_links l ON l.processing_job_id=j.id
            WHERE p.sync_run_id=? ORDER BY """ + if (forUpdate) "p.id FOR UPDATE OF p" else "p.page_no",
                id,
            ).map {
                IndustryMasterSyncPageRecord(
                    it.get("id", Long::class.javaObjectType)!!,
                    it.get("page_no", Int::class.javaObjectType)!!,
                    it.get("content_hash", String::class.java)!!,
                    it.get("current_processing_job_id", Long::class.javaObjectType)!!,
                    it.get("parser_contract_version", String::class.java)!!,
                    it.get("status", String::class.java)!!,
                    it.get("item_count", Int::class.javaObjectType)!!,
                    mapper.readTree(it.get("payload_json", String::class.java)!!),
                    it.get("published_processing_job_id", Long::class.javaObjectType),
                    it.get("source", String::class.java)!!,
                    it.get("operation", String::class.java)!!,
                    it.get("request_key", String::class.java)!!,
                    mapper.readTree(it.get("request_params", String::class.java)!!),
                    it.get("fetched_at", OffsetDateTime::class.java)!!,
                )
            }.sortedBy { it.pageNo }

    override fun saveValidation(
        id: Long,
        validation: IndustryMasterSyncValidation,
        at: OffsetDateTime,
    ) {
        val changed =
            dsl.execute(
                """UPDATE industry_master_sync_runs SET status=?,validation_revision=?,
            parser_contract_version='industry-master-v3',manifest_digest=?,final_unresolved_item_count=?,
            final_deferred_relation_item_count=?,resolved_name_count=?,added_relation_count=?,updated_relation_count=?,
            deactivated_relation_count=?,accepted_relation_pair_count=?,updated_at=?::timestamptz,validated_at=?::timestamptz,applied_at=?::timestamptz
            WHERE id=? AND status NOT IN ('APPLIED','PARTIALLY_APPLIED')""",
                validation.status,
                validation.revision,
                validation.manifestDigest,
                validation.unresolved,
                validation.deferred,
                validation.resolvedNames,
                validation.added,
                validation.updated,
                validation.deactivated,
                validation.accepted,
                at,
                at,
                at.takeIf { validation.status == "APPLIED" || validation.status == "PARTIALLY_APPLIED" },
                id,
            )
        if (changed != 1) invalid()
    }

    override fun selectPublishedJobs(
        id: Long,
        pages: List<IndustryMasterSyncPageRecord>,
    ) {
        pages.sortedBy { it.id }.forEach { page ->
            if (dsl.execute(
                    """UPDATE industry_source_payloads SET published_processing_job_id=?
                WHERE id=? AND sync_run_id=? AND current_processing_job_id=? AND published_processing_job_id IS NULL""",
                    page.processingJobId,
                    page.id,
                    id,
                    page.processingJobId,
                ) != 1
            ) {
                invalid()
            }
        }
    }

    /** DB CHECK로 묶인 nullable metadata·최종 집계를 손실 없이 읽는다. */
    private fun Record.toRun(): IndustryMasterSyncRunRecord =
        IndustryMasterSyncRunRecord(
            get("id", Long::class.javaObjectType)!!,
            get("producer_run_key", String::class.java)!!,
            get("num_of_rows", Int::class.javaObjectType)!!,
            get("previous_applied_run_id", Long::class.javaObjectType),
            get("total_count", Int::class.javaObjectType),
            get("expected_page_count", Int::class.javaObjectType),
            get("status", String::class.java)!!,
            get("validation_revision", Long::class.javaObjectType),
            get("parser_contract_version", String::class.java),
            get("manifest_digest", String::class.java),
            get("final_unresolved_item_count", Int::class.javaObjectType),
            get("final_deferred_relation_item_count", Int::class.javaObjectType),
            get("resolved_name_count", Int::class.javaObjectType),
            get("added_relation_count", Int::class.javaObjectType),
            get("updated_relation_count", Int::class.javaObjectType),
            get("deactivated_relation_count", Int::class.javaObjectType),
            get("accepted_relation_pair_count", Int::class.javaObjectType),
        )

    private fun invalid(): Nothing = throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
}
