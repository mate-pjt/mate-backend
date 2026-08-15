package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeIndustryReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_INCLUSION_RELATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component

/** 최신 면허제한 원문의 직접 근거와 처리 당시 업종 포함 관계를 하나의 공개 조회 집합으로 병합한다. */
@Component
class BidNoticeFinalIndustryReader(
    private val dsl: DSLContext,
) {
    fun findByBidNoticeIds(bidNoticeIds: Collection<Long>): Map<Long, List<BidNoticeIndustryReadModel>> {
        if (bidNoticeIds.isEmpty()) return emptyMap()
        val candidates =
            listOf(findRequirements(bidNoticeIds), findAllowed(bidNoticeIds), findSnapshots(bidNoticeIds))
                .flatMap { source -> source.entries }
                .groupBy({ it.key }, { it.value })
                .mapValues { (_, groups) -> groups.flatten() }
        return bidNoticeIds.associateWith { id -> merge(candidates[id].orEmpty()) }
    }

    private fun findRequirements(ids: Collection<Long>): Map<Long, List<Candidate>> {
        val latest = BID_NOTICE_LICENSE_LIMIT_GROUPS.`as`("final_required_latest_groups")
        return dsl
            .select(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.REQUIRED_INDUSTRY_ID,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_CODE,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_NAME,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.RAW_LICENSE_NAME,
                INDUSTRIES.ID,
                INDUSTRIES.CODE,
                INDUSTRIES.NAME,
            ).from(BID_NOTICE_LICENSE_LIMIT_GROUPS)
            .join(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
            .on(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.ID))
            .leftJoin(INDUSTRIES)
            .on(
                INDUSTRIES.ID
                    .eq(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.REQUIRED_INDUSTRY_ID)
                    .and(INDUSTRIES.DELETED_AT.isNull)
                    .and(INDUSTRIES.IS_ACTIVE.isTrue),
            ).where(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.`in`(ids))
            .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT.isNull)
            .and(latestCondition(latest))
            .orderBy(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.asc(),
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.asc(),
            ).fetch()
            .mapNotNull {
                val code = (it[INDUSTRIES.CODE] ?: it[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_CODE]).notBlankOrNull()
                val activeName = it[INDUSTRIES.NAME].notBlankOrNull()
                val name =
                    activeName
                        ?: it[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_NAME].notBlankOrNull()
                        ?: it[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.RAW_LICENSE_NAME].notBlankOrNull()
                if (code == null && name == null) {
                    null
                } else {
                    it[BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID]!! to
                        Candidate(
                            code = code,
                            name = name ?: code!!,
                            mapped = it[INDUSTRIES.ID] != null,
                            status =
                                if (it[INDUSTRIES.ID] != null) {
                                    BidNoticeIndustryReferenceStatus.ACTIVE
                                } else {
                                    BidNoticeIndustryReferenceStatus.UNMAPPED
                                },
                            source = BidNoticeIndustrySource.NOTICE_API,
                            nameRank = if (activeName != null) ACTIVE_NAME_RANK else NOTICE_NAME_RANK,
                            order =
                                candidateOrder(
                                    groupNo = it[BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO],
                                    requirementSequenceNo = it[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO],
                                    requirementId = it[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID],
                                    sourceRank = REQUIRED_SOURCE_RANK,
                                    sourceSequenceNo = 0,
                                    sourceId = it[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID],
                                ),
                        )
                }
            }.groupBy({ it.first }, { it.second })
    }

    private fun findAllowed(ids: Collection<Long>): Map<Long, List<Candidate>> {
        val latest = BID_NOTICE_LICENSE_LIMIT_GROUPS.`as`("final_allowed_latest_groups")
        return dsl
            .select(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO,
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.ID,
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.INDUSTRY_ID,
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.PARSED_INDUSTRY_CODE,
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.PARSED_INDUSTRY_NAME,
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.RAW_INDUSTRY_NAME,
                INDUSTRIES.ID,
                INDUSTRIES.CODE,
                INDUSTRIES.NAME,
            ).from(BID_NOTICE_LICENSE_LIMIT_GROUPS)
            .join(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
            .on(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.ID))
            .join(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES)
            .on(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.REQUIREMENT_ID.eq(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID))
            .leftJoin(INDUSTRIES)
            .on(
                INDUSTRIES.ID
                    .eq(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.INDUSTRY_ID)
                    .and(INDUSTRIES.DELETED_AT.isNull)
                    .and(INDUSTRIES.IS_ACTIVE.isTrue),
            ).where(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.`in`(ids))
            .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.DELETED_AT.isNull)
            .and(latestCondition(latest))
            .orderBy(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.asc(),
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.asc(),
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.ID.asc(),
            ).fetchGroups(
                { it[BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID]!! },
                {
                    Candidate(
                        code = it[INDUSTRIES.CODE] ?: it[BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.PARSED_INDUSTRY_CODE],
                        name =
                            it[INDUSTRIES.NAME]
                                ?: it[BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.PARSED_INDUSTRY_NAME]
                                ?: it[BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.RAW_INDUSTRY_NAME]
                                ?: persistenceError("면허제한 허용 업종명이 없습니다."),
                        mapped = it[INDUSTRIES.ID] != null,
                        status =
                            if (it[INDUSTRIES.ID] != null) {
                                BidNoticeIndustryReferenceStatus.ACTIVE
                            } else {
                                BidNoticeIndustryReferenceStatus.UNMAPPED
                            },
                        source = BidNoticeIndustrySource.NOTICE_API,
                        nameRank = if (it[INDUSTRIES.NAME] != null) ACTIVE_NAME_RANK else NOTICE_NAME_RANK,
                        order =
                            candidateOrder(
                                groupNo = it[BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO],
                                requirementSequenceNo = it[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO],
                                requirementId = it[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID],
                                sourceRank = ALLOWED_SOURCE_RANK,
                                sourceSequenceNo = 0,
                                sourceId = it[BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.ID],
                            ),
                    )
                },
            )
    }

    private fun findSnapshots(ids: Collection<Long>): Map<Long, List<Candidate>> {
        val latest = BID_NOTICE_LICENSE_LIMIT_GROUPS.`as`("final_snapshot_latest_groups")
        return dsl
            .select(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.ID,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_ID,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_CODE,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_NAME,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REFERENCE_STATUS,
                INDUSTRY_INCLUSION_RELATIONS.ID,
                INDUSTRY_INCLUSION_RELATIONS.SEQUENCE_NO,
                INDUSTRIES.NAME,
            ).from(BID_NOTICE_LICENSE_LIMIT_GROUPS)
            .join(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
            .on(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.ID))
            .join(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS)
            .on(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REQUIREMENT_ID.eq(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID))
            .join(INDUSTRY_INCLUSION_RELATIONS)
            .on(INDUSTRY_INCLUSION_RELATIONS.ID.eq(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_INCLUSION_RELATION_ID))
            .leftJoin(INDUSTRIES)
            .on(
                INDUSTRIES.ID
                    .eq(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_ID)
                    .and(INDUSTRIES.DELETED_AT.isNull)
                    .and(INDUSTRIES.IS_ACTIVE.isTrue),
            ).where(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.`in`(ids))
            .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.DELETED_AT.isNull)
            .and(latestCondition(latest))
            .orderBy(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.asc(),
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.asc(),
                INDUSTRY_INCLUSION_RELATIONS.SEQUENCE_NO.asc(),
                INDUSTRY_INCLUSION_RELATIONS.ID.asc(),
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.ID.asc(),
            ).fetchGroups(
                { it[BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID]!! },
                {
                    val status =
                        BidNoticeIndustryReferenceStatus.valueOf(
                            it[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REFERENCE_STATUS]!!,
                        )
                    Candidate(
                        code = it[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_CODE],
                        name = it[INDUSTRIES.NAME] ?: it[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_NAME]!!,
                        mapped = it[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_ID] != null,
                        status = status,
                        source = BidNoticeIndustrySource.INDUSTRY_MASTER,
                        nameRank = if (it[INDUSTRIES.NAME] != null) ACTIVE_NAME_RANK else SNAPSHOT_NAME_RANK,
                        order =
                            candidateOrder(
                                groupNo = it[BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO],
                                requirementSequenceNo = it[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO],
                                requirementId = it[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID],
                                sourceRank = SNAPSHOT_SOURCE_RANK,
                                sourceSequenceNo = it[INDUSTRY_INCLUSION_RELATIONS.SEQUENCE_NO],
                                sourceId = it[INDUSTRY_INCLUSION_RELATIONS.ID],
                            ),
                    )
                },
            )
    }

    private fun latestCondition(latest: org.jooq.Table<out org.jooq.Record>) =
        BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID.eq(
            DSL
                .select(DSL.max(latest.field("source_payload_id", Long::class.java)))
                .from(latest)
                .where(latest.field("bid_notice_id", Long::class.java)!!.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID))
                .and(latest.field("deleted_at", java.time.OffsetDateTime::class.java)!!.isNull),
        )

    private fun merge(values: List<Candidate>): List<BidNoticeIndustryReadModel> {
        val merged = mutableListOf<MergedIndustry>()
        values
            .groupBy { it.code?.let { code -> "code:$code" } ?: "name:${it.name.trim()}" }
            .values
            .forEach { group ->
                val orderedGroup = group.sorted()
                var preferred = orderedGroup.first()
                var referenceStatus = preferred.status
                var mappedToMaster = false
                val sources = linkedSetOf<BidNoticeIndustrySource>()

                orderedGroup.forEach { candidate ->
                    if (candidate.nameRank < preferred.nameRank) preferred = candidate
                    if (candidate.status.priority < referenceStatus.priority) referenceStatus = candidate.status
                    mappedToMaster = mappedToMaster || candidate.mapped
                    sources += candidate.source
                }

                merged +=
                    MergedIndustry(
                        order = orderedGroup.first().order,
                        value =
                            BidNoticeIndustryReadModel(
                                code = preferred.code,
                                name = preferred.name,
                                mappedToMaster = mappedToMaster,
                                referenceStatus = referenceStatus,
                                sources = sources,
                            ),
                    )
            }
        return merged.sorted().map(MergedIndustry::value)
    }

    private fun candidateOrder(
        groupNo: Int?,
        requirementSequenceNo: Int?,
        requirementId: Long?,
        sourceRank: Int,
        sourceSequenceNo: Int?,
        sourceId: Long?,
    ): CandidateOrder =
        CandidateOrder(
            groupNo = groupNo ?: persistenceError("면허제한 그룹 번호가 없습니다."),
            requirementSequenceNo =
                requirementSequenceNo ?: persistenceError("면허제한 요구조건 순번이 없습니다."),
            requirementId = requirementId ?: persistenceError("면허제한 요구조건 id가 없습니다."),
            sourceRank = sourceRank,
            sourceSequenceNo = sourceSequenceNo ?: persistenceError("면허제한 업종 원천 순번이 없습니다."),
            sourceId = sourceId ?: persistenceError("면허제한 업종 원천 id가 없습니다."),
        )

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private fun String?.notBlankOrNull(): String? = this?.takeIf(String::isNotBlank)

    private data class Candidate(
        val code: String?,
        val name: String,
        val mapped: Boolean,
        val status: BidNoticeIndustryReferenceStatus,
        val source: BidNoticeIndustrySource,
        val nameRank: Int,
        val order: CandidateOrder,
    ) : Comparable<Candidate> {
        override fun compareTo(other: Candidate): Int = order.compareTo(other.order)
    }

    private data class MergedIndustry(
        val order: CandidateOrder,
        val value: BidNoticeIndustryReadModel,
    ) : Comparable<MergedIndustry> {
        override fun compareTo(other: MergedIndustry): Int = order.compareTo(other.order)
    }

    private data class CandidateOrder(
        val groupNo: Int,
        val requirementSequenceNo: Int,
        val requirementId: Long,
        val sourceRank: Int,
        val sourceSequenceNo: Int,
        val sourceId: Long,
    ) : Comparable<CandidateOrder> {
        override fun compareTo(other: CandidateOrder): Int {
            if (groupNo != other.groupNo) return groupNo.compareTo(other.groupNo)
            if (requirementSequenceNo != other.requirementSequenceNo) {
                return requirementSequenceNo.compareTo(other.requirementSequenceNo)
            }
            if (requirementId != other.requirementId) return requirementId.compareTo(other.requirementId)
            if (sourceRank != other.sourceRank) return sourceRank.compareTo(other.sourceRank)
            if (sourceSequenceNo != other.sourceSequenceNo) return sourceSequenceNo.compareTo(other.sourceSequenceNo)
            return sourceId.compareTo(other.sourceId)
        }
    }

    private val BidNoticeIndustryReferenceStatus.priority: Int
        get() =
            when (this) {
                BidNoticeIndustryReferenceStatus.ACTIVE -> 0
                BidNoticeIndustryReferenceStatus.LEGACY_COMPATIBLE -> 1
                BidNoticeIndustryReferenceStatus.UNMAPPED -> 2
            }

    private companion object {
        private const val ACTIVE_NAME_RANK = 0
        private const val SNAPSHOT_NAME_RANK = 1
        private const val NOTICE_NAME_RANK = 2
        private const val REQUIRED_SOURCE_RANK = 0
        private const val ALLOWED_SOURCE_RANK = 1
        private const val SNAPSHOT_SOURCE_RANK = 2
    }
}
