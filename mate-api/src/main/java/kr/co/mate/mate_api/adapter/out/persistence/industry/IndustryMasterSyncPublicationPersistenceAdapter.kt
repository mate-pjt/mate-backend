package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncPublicationPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncPublicationState
import kr.co.mate.mate_api.domain.industry.IndustryActiveRelation
import kr.co.mate.mate_api.domain.industry.IndustryRelationObservation
import kr.co.mate.mate_api.domain.industry.IndustryRelationSetChange
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** V59가 전체 관계 게시를 직렬화하고 source 코드순 잠금이 공고 스냅샷의 동시 읽기와 교체를 직렬화한다. */
@Repository
class IndustryMasterSyncPublicationPersistenceAdapter(
    dsl: DSLContext,
) : IndustryMasterSyncPublicationPort {
    private val dsl = dsl.privateIndustryContext()

    override fun inspect(
        observations: List<IndustryRelationObservation>,
        baseline: Long?,
        lock: Boolean,
    ): IndustryMasterSyncPublicationState {
        if (lock && dsl.connectionResult { it.autoCommit }) invalid()
        val activeCodes =
            dsl
                .fetch(
                    """SELECT DISTINCT i.code FROM industry_inclusion_relations r
            JOIN industries i ON i.id=r.source_industry_id WHERE r.deleted_at IS NULL""",
                ).map { it.get("code", String::class.java)!! }
        val observedCodes = observations.map { it.sourceCode }.toSet()
        val codes = (activeCodes + observedCodes).distinct().sorted()
        val sourceIds = linkedMapOf<String, Long>()
        val available = mutableSetOf<String>()
        // chunk 사이에도 전체 코드 순서를 유지한다. 삭제·비활성 행을 잠금에서 빼면 snapshot writer와 순서가 달라진다.
        codes.chunked(500).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            dsl
                .fetch(
                    "SELECT id,code,deleted_at FROM industries WHERE code IN ($placeholders) ORDER BY code" +
                        if (lock) " FOR UPDATE" else "",
                    *chunk.toTypedArray(),
                ).forEach {
                    val code = it.get("code", String::class.java)!!
                    sourceIds[code] = it.get("id", Long::class.javaObjectType)!!
                    if (it.get("deleted_at") == null) available += code
                }
        }
        val active =
            dsl
                .fetch(
                    """SELECT r.id,i.code,r.included_industry_code,r.included_industry_name
            FROM industry_inclusion_relations r JOIN industries i ON i.id=r.source_industry_id
            WHERE r.deleted_at IS NULL ORDER BY i.code,r.id""" + if (lock) " FOR UPDATE OF r" else "",
                ).map {
                    IndustryActiveRelation(
                        it.get("id", Long::class.javaObjectType)!!,
                        it.get("code", String::class.java)!!,
                        it.get("included_industry_code", String::class.java)!!,
                        it.get("included_industry_name", String::class.java)!!,
                    )
                }
        val ancestors =
            dsl
                .fetch(
                    """WITH RECURSIVE applied_chain AS (
            SELECT id,previous_applied_run_id FROM industry_master_sync_runs WHERE id=? AND status IN ('APPLIED','PARTIALLY_APPLIED')
            UNION ALL SELECT r.id,r.previous_applied_run_id FROM industry_master_sync_runs r
            JOIN applied_chain p ON r.id=p.previous_applied_run_id WHERE r.status IN ('APPLIED','PARTIALLY_APPLIED')
            ) SELECT id FROM applied_chain""",
                    baseline,
                ).map { it.get("id", Long::class.javaObjectType)!! }
                .toSet()
        val activePairs = active.map { it.pair }.toSet()
        val observedPairs = observations.map { it.pair }.toSet()
        val unverified = mutableSetOf<Pair<String, String>>()
        observedCodes.sorted().chunked(500).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            // 가장 최근 삭제 하나의 출처만 인정한다. 오래된 정상 삭제가 이후의 불명확한 삭제를 덮지 못한다.
            dsl
                .fetch(
                    """SELECT DISTINCT ON (i.code,r.included_industry_code)
                i.code,r.included_industry_code,r.deactivated_by_sync_run_id
                FROM industry_inclusion_relations r JOIN industries i ON i.id=r.source_industry_id
                WHERE i.code IN ($placeholders) AND r.deleted_at IS NOT NULL
                ORDER BY i.code,r.included_industry_code,r.deleted_at DESC,r.id DESC""",
                    *chunk.toTypedArray(),
                ).forEach {
                    val pair = it.get("code", String::class.java)!! to it.get("included_industry_code", String::class.java)!!
                    if (pair in observedPairs &&
                        pair !in activePairs &&
                        it.get("deactivated_by_sync_run_id", Long::class.javaObjectType) !in ancestors
                    ) {
                        unverified += pair
                    }
                }
        }
        return IndustryMasterSyncPublicationState(sourceIds, active, observedCodes - available, unverified)
    }

    override fun apply(
        runId: Long,
        state: IndustryMasterSyncPublicationState,
        change: IndustryRelationSetChange,
        at: OffsetDateTime,
    ) {
        if (change.blocked || dsl.connectionResult { it.autoCommit }) invalid()
        val current = state.active.associateBy { it.pair }
        val closed = change.deactivated + change.updated.map { current[it.pair] ?: invalid() }
        val closes =
            closed.sortedBy { it.id }.map { row ->
                dsl.query(
                    """UPDATE industry_inclusion_relations
            SET deleted_at=?::timestamptz,updated_at=?::timestamptz,deactivated_by_sync_run_id=?
            WHERE id=? AND deleted_at IS NULL""",
                    at,
                    at,
                    runId,
                    row.id,
                )
            }
        if (closes.isNotEmpty() && dsl.batch(closes).execute().any { it != 1 }) invalid()
        val additions =
            (change.added + change.updated).sortedWith(compareBy({ it.sourceCode }, { it.includedCode })).map { observation ->
                dsl.query(
                    """INSERT INTO industry_inclusion_relations
                (source_industry_id,source_payload_id,sequence_no,included_industry_code,included_industry_name,sync_run_id,created_at,updated_at)
                VALUES (?,?,?,?,?,?,?::timestamptz,?::timestamptz)""",
                    state.sourceIds[observation.sourceCode] ?: invalid(),
                    observation.sourcePayloadId,
                    observation.sequenceNo,
                    observation.includedCode,
                    observation.includedName,
                    runId,
                    at,
                    at,
                )
            }
        if (additions.isNotEmpty() && dsl.batch(additions).execute().any { it != 1 }) invalid()
    }

    private fun invalid(): Nothing = throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
}
