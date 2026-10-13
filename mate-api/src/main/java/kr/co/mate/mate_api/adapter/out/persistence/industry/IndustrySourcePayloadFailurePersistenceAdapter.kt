package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadFailureItem
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadFailurePort
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 실패 중복은 위치 unique index로 막으며 raw-job 범위를 벗어나 조회하지 않는다. */
@Repository
class IndustrySourcePayloadFailurePersistenceAdapter(
    dsl: DSLContext,
) : IndustrySourcePayloadFailurePort {
    private val dsl = dsl.privateIndustryContext()

    override fun save(
        payloadId: Long,
        jobId: Long,
        failures: List<IndustrySourcePayloadFailureItem>,
        at: OffsetDateTime,
        validationRevision: Long?,
    ) {
        if (failures.isEmpty()) return
        dsl
            .batch(
                failures.map {
                    dsl.query(
                        """INSERT INTO industry_source_payload_item_failures
                    (source_payload_id,processing_job_id,item_index,group_index,scope,error_code,error_field,created_at,validation_revision)
                    VALUES (?,?,?,?,?,?,?,?::timestamptz,?) ON CONFLICT DO NOTHING""",
                        payloadId,
                        jobId,
                        it.itemIndex,
                        it.groupIndex,
                        it.scope,
                        it.errorCode,
                        it.errorField,
                        at,
                        validationRevision,
                    )
                },
            ).execute()
    }

    override fun find(
        payloadId: Long,
        jobId: Long,
        afterFailureId: Long?,
        limit: Int,
        validationRevision: Long?,
    ): List<IndustrySourcePayloadFailureItem> =
        dsl
            .fetch(
                """SELECT * FROM industry_source_payload_item_failures
                WHERE source_payload_id=? AND processing_job_id=? AND validation_revision IS NOT DISTINCT FROM ?::bigint
                AND id>? ORDER BY id LIMIT ?""",
                payloadId,
                jobId,
                validationRevision,
                afterFailureId ?: 0L,
                limit,
            ).map {
                IndustrySourcePayloadFailureItem(
                    it.get("item_index", Int::class.javaObjectType)!!,
                    it.get("group_index", Int::class.javaObjectType),
                    it.get("scope", String::class.java)!!,
                    it.get("error_code", String::class.java)!!,
                    it.get("error_field", String::class.java),
                    it.get("id", Long::class.javaObjectType)!!,
                )
            }
}
