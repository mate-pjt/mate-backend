package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitInclusionSnapshotResult
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_INCLUSION_RELATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Query
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 신규 Finalizer와 backfill이 공유하는 업종 포함 관계 snapshot whole-set writer다. */
@Component
class BidNoticeLicenseLimitInclusionSnapshotWriter(
    private val dsl: DSLContext,
) {
    /**
     * 호출자 transaction에서 공고의 요구 업종을 제한 코드로 조회해 명시된 허용 업종 근거만 고정한다.
     * @param requirementIds 현재 반영할 공고 요구 행. empty는 변경할 요구 없음이다.
     * @param synchronizedAt snapshot 저장·비활성화에 사용하는 처리 시각
     * @return 처리 요구 수와 활성 마스터/구 업종 호환 근거 수, 변경된 snapshot 수
     * @throws MateException 요구 행이 누락되거나 저장 결과가 일치하지 않을 때
     */
    fun synchronize(
        requirementIds: Collection<Long>,
        synchronizedAt: OffsetDateTime,
    ): BidNoticeLicenseLimitInclusionSnapshotResult {
        val distinctRequirementIds = requirementIds.distinct().sorted()
        if (distinctRequirementIds.isEmpty()) return BidNoticeLicenseLimitInclusionSnapshotResult(0, 0, 0, 0)

        val requirements = findRequirements(distinctRequirementIds)
        if (requirements.size != distinctRequirementIds.size) {
            persistenceError(
                "snapshot 대상 면허제한 요구조건 수가 일치하지 않습니다. " +
                    "requested=${distinctRequirementIds.size}, found=${requirements.size}",
            )
        }

        // 요구 A를 제한 코드로 조회해 A→B만 보강한다. B를 요구한다고 A를 역으로 추가하지 않는다.
        val sourceIndustryIds = lockSourceIndustries(requirements.mapNotNull(Requirement::sourceIndustryCode).distinct())
        val relations = findActiveRelations(sourceIndustryIds)
        val includedIndustries =
            findActiveIncludedIndustries(
                relations.values
                    .flatten()
                    .map(Relation::industryCode)
                    .distinct(),
            )
        // 현재 마스터가 없는 허용 코드도 원문 코드·이름으로 남기고 처리 당시 근거를 고정한다.
        val existing = lockExistingSnapshots(distinctRequirementIds)
        val activeByKey = existing.filter { it.deletedAt == null }.associateBy(Snapshot::key)
        val latestDeletedByKey =
            existing
                .filter { it.deletedAt != null }
                .groupBy(Snapshot::key)
                .mapValues { (_, rows) -> rows.maxBy(Snapshot::id) }

        val incoming =
            requirements
                .flatMap { requirement ->
                    val sourceIndustryId = requirement.sourceIndustryCode?.let(sourceIndustryIds::get) ?: return@flatMap emptyList()
                    relations[sourceIndustryId].orEmpty().map { relation ->
                        val industry = includedIndustries[relation.industryCode]
                        IncomingSnapshot(
                            requirementId = requirement.id,
                            relationId = relation.id,
                            industrySourcePayloadId = relation.sourcePayloadId,
                            industryId = industry?.id,
                            industryCode = relation.industryCode,
                            industryName = industry?.name ?: relation.industryName,
                            referenceStatus = if (industry == null) LEGACY_COMPATIBLE else ACTIVE,
                        )
                    }
                }.sortedWith(compareBy(IncomingSnapshot::requirementId, IncomingSnapshot::industryCode))

        val incomingByKey = incoming.associateBy(IncomingSnapshot::key)
        val deactivateQueries = activeByKey.filterKeys { it !in incomingByKey }.values.map { it.deactivate(synchronizedAt) }
        val saveQueries =
            incoming.mapNotNull { value ->
                val active = activeByKey[value.key]
                when {
                    active != null && active.matches(value) -> null
                    active != null -> active.update(value, synchronizedAt)
                    else ->
                        latestDeletedByKey[value.key]?.update(value, synchronizedAt)
                            ?: value.insert(synchronizedAt)
                }
            }
        val updatedSnapshotCount =
            executeExactlyOne(deactivateQueries, "면허제한 포함 관계 snapshot 비활성화") +
                executeExactlyOne(saveQueries, "면허제한 포함 관계 snapshot 저장")

        return BidNoticeLicenseLimitInclusionSnapshotResult(
            requirementCount = requirements.size,
            activeSnapshotCount = incoming.count { it.referenceStatus == ACTIVE },
            legacyCompatibleSnapshotCount = incoming.count { it.referenceStatus == LEGACY_COMPATIBLE },
            updatedSnapshotCount = updatedSnapshotCount,
        )
    }

    private fun findRequirements(requirementIds: List<Long>): List<Requirement> =
        dsl
            .select(
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_CODE,
                INDUSTRIES.CODE,
            ).from(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
            .leftJoin(INDUSTRIES)
            .on(INDUSTRIES.ID.eq(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.REQUIRED_INDUSTRY_ID))
            .where(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.`in`(requirementIds))
            .and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.asc())
            .fetch { row ->
                Requirement(
                    id = row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID] ?: persistenceError("면허제한 요건 id가 없습니다."),
                    sourceIndustryCode = row[INDUSTRIES.CODE] ?: row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_CODE],
                )
            }

    /** 업종 정규화와 같은 코드 오름차순으로 제한 업종을 잠가 관계 버전 혼합과 역순 잠금 경합을 막는다. */
    private fun lockSourceIndustries(codes: List<String>): Map<String, Long> {
        if (codes.isEmpty()) return emptyMap()
        return dsl
            .select(INDUSTRIES.CODE, INDUSTRIES.ID)
            .from(INDUSTRIES)
            .where(INDUSTRIES.CODE.`in`(codes))
            .and(INDUSTRIES.DELETED_AT.isNull)
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .orderBy(INDUSTRIES.CODE.asc())
            .forUpdate()
            .fetchMap(INDUSTRIES.CODE, INDUSTRIES.ID)
            .mapKeys { it.key ?: persistenceError("기준 업종 코드가 없습니다.") }
            .mapValues { it.value ?: persistenceError("기준 업종 id가 없습니다.") }
    }

    private fun findActiveRelations(sourceIndustryIds: Map<String, Long>): Map<Long, List<Relation>> {
        if (sourceIndustryIds.isEmpty()) return emptyMap()
        val records =
            dsl
                .select(
                    INDUSTRY_INCLUSION_RELATIONS.ID,
                    INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID,
                    INDUSTRY_INCLUSION_RELATIONS.SOURCE_PAYLOAD_ID,
                    INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_CODE,
                    INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_NAME,
                ).from(INDUSTRY_INCLUSION_RELATIONS)
                .where(INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID.`in`(sourceIndustryIds.values))
                .and(INDUSTRY_INCLUSION_RELATIONS.DELETED_AT.isNull)
                .orderBy(INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID.asc(), INDUSTRY_INCLUSION_RELATIONS.SEQUENCE_NO.asc())
                .fetch()

        val relationsBySourceIndustryId = linkedMapOf<Long, MutableList<Relation>>()
        for (row in records) {
            val sourceIndustryId =
                row[INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID]
                    ?: persistenceError("관계 기준 업종 id가 없습니다.")
            val relation =
                Relation(
                    id = row[INDUSTRY_INCLUSION_RELATIONS.ID] ?: persistenceError("업종 포함 관계 id가 없습니다."),
                    sourcePayloadId =
                        row[INDUSTRY_INCLUSION_RELATIONS.SOURCE_PAYLOAD_ID]
                            ?: persistenceError("업종 포함 관계 원문 id가 없습니다."),
                    industryCode =
                        row[INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_CODE]
                            ?: persistenceError("포함 업종 코드가 없습니다."),
                    industryName =
                        row[INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_NAME]
                            ?: persistenceError("포함 업종명이 없습니다."),
                )
            val sourceRelations = relationsBySourceIndustryId[sourceIndustryId]
            if (sourceRelations == null) {
                relationsBySourceIndustryId[sourceIndustryId] = mutableListOf(relation)
            } else {
                sourceRelations += relation
            }
        }
        return relationsBySourceIndustryId
    }

    private fun findActiveIncludedIndustries(codes: List<String>): Map<String, ActiveIndustry> {
        if (codes.isEmpty()) return emptyMap()
        return dsl
            .select(INDUSTRIES.CODE, INDUSTRIES.ID, INDUSTRIES.NAME)
            .from(INDUSTRIES)
            .where(INDUSTRIES.CODE.`in`(codes))
            .and(INDUSTRIES.DELETED_AT.isNull)
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .fetch { row ->
                val code = row[INDUSTRIES.CODE] ?: persistenceError("포함 업종 코드가 없습니다.")
                code to
                    ActiveIndustry(
                        id = row[INDUSTRIES.ID] ?: persistenceError("포함 업종 id가 없습니다."),
                        name = row[INDUSTRIES.NAME] ?: persistenceError("포함 업종명이 없습니다."),
                    )
            }.toMap()
    }

    private fun lockExistingSnapshots(requirementIds: List<Long>): List<Snapshot> =
        dsl
            .select(
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.ID,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REQUIREMENT_ID,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_INCLUSION_RELATION_ID,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_SOURCE_PAYLOAD_ID,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_ID,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_CODE,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_NAME,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REFERENCE_STATUS,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.DELETED_AT,
            ).from(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS)
            .where(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REQUIREMENT_ID.`in`(requirementIds))
            .orderBy(
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REQUIREMENT_ID.asc(),
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.ID.asc(),
            ).forUpdate()
            .fetch { row ->
                Snapshot(
                    id = row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.ID]!!,
                    requirementId = row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REQUIREMENT_ID]!!,
                    relationId = row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_INCLUSION_RELATION_ID]!!,
                    industrySourcePayloadId = row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_SOURCE_PAYLOAD_ID]!!,
                    industryId = row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_ID],
                    industryCode = row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_CODE]!!,
                    industryName = row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_NAME]!!,
                    referenceStatus = row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REFERENCE_STATUS]!!,
                    deletedAt = row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.DELETED_AT],
                )
            }

    private fun Snapshot.matches(value: IncomingSnapshot): Boolean =
        relationId == value.relationId &&
            industrySourcePayloadId == value.industrySourcePayloadId &&
            industryId == value.industryId &&
            industryCode == value.industryCode &&
            industryName == value.industryName &&
            referenceStatus == value.referenceStatus

    private fun Snapshot.deactivate(at: OffsetDateTime): Query =
        dsl
            .update(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.DELETED_AT, at)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.UPDATED_AT, at)
            .where(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.ID.eq(id))

    private fun Snapshot.update(
        value: IncomingSnapshot,
        at: OffsetDateTime,
    ): Query =
        dsl
            .update(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_INCLUSION_RELATION_ID, value.relationId)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_SOURCE_PAYLOAD_ID, value.industrySourcePayloadId)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_ID, value.industryId)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_CODE, value.industryCode)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_NAME, value.industryName)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REFERENCE_STATUS, value.referenceStatus)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.DELETED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.UPDATED_AT, at)
            .where(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.ID.eq(id))

    private fun IncomingSnapshot.insert(at: OffsetDateTime): Query =
        dsl
            .insertInto(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REQUIREMENT_ID, requirementId)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_INCLUSION_RELATION_ID, relationId)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_SOURCE_PAYLOAD_ID, industrySourcePayloadId)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_ID, industryId)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_CODE, industryCode)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_NAME, industryName)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REFERENCE_STATUS, referenceStatus)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.CREATED_AT, at)
            .set(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.UPDATED_AT, at)

    private fun executeExactlyOne(
        queries: List<Query>,
        operation: String,
    ): Int {
        queries.chunked(MUTATION_BATCH_SIZE).forEach { chunk ->
            dsl
                .batch(chunk)
                .execute()
                .firstOrNull { it != 1 }
                ?.let { persistenceError("$operation 결과가 올바르지 않습니다. affectedRows=$it") }
        }
        return queries.size
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class Requirement(
        val id: Long,
        val sourceIndustryCode: String?,
    )

    private data class Relation(
        val id: Long,
        val sourcePayloadId: Long,
        val industryCode: String,
        val industryName: String,
    )

    private data class ActiveIndustry(
        val id: Long,
        val name: String,
    )

    private data class Snapshot(
        val id: Long,
        val requirementId: Long,
        val relationId: Long,
        val industrySourcePayloadId: Long,
        val industryId: Long?,
        val industryCode: String,
        val industryName: String,
        val referenceStatus: String,
        val deletedAt: OffsetDateTime?,
    ) {
        val key = SnapshotKey(requirementId, industryCode)
    }

    private data class SnapshotKey(
        val requirementId: Long,
        val industryCode: String,
    )

    private data class IncomingSnapshot(
        val requirementId: Long,
        val relationId: Long,
        val industrySourcePayloadId: Long,
        val industryId: Long?,
        val industryCode: String,
        val industryName: String,
        val referenceStatus: String,
    ) {
        val key = SnapshotKey(requirementId, industryCode)
    }

    private companion object {
        private const val ACTIVE = "ACTIVE"
        private const val LEGACY_COMPATIBLE = "LEGACY_COMPATIBLE"
        private const val MUTATION_BATCH_SIZE = 200
    }
}
