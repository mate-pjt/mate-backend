package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeLicenseLimitPublicationSourceReader
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationCandidate
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationSelectionPort
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATION_SOURCES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 현재 HAS_ROWS 게시 원문의 active 요구조건 cursor와 공고 행 잠금을 제공한다. */
@Repository
class IndustryInclusionReconciliationSelectionPersistenceAdapter(
    private val dsl: DSLContext,
    private val publicationSourceReader: BidNoticeLicenseLimitPublicationSourceReader,
) : IndustryInclusionReconciliationSelectionPort {
    override fun findCandidates(
        afterRequirementId: Long?,
        limit: Int,
    ): List<IndustryInclusionReconciliationCandidate> {
        val cursorCondition =
            afterRequirementId
                ?.let { BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.gt(it) }
                ?: DSL.noCondition()
        return fetchCurrentCandidates(cursorCondition, limit, requireRequirementSourceMatch = true)
    }

    /** 수집 완료와 같은 공고 ID 오름차순으로 잠가 게시 교체와 재계산을 직렬화한다. */
    override fun lockBidNotices(bidNoticeIds: Collection<Long>) {
        val ids = bidNoticeIds.distinct().sorted()
        if (ids.isEmpty()) return

        dsl
            .select(BID_NOTICES.ID)
            .from(BID_NOTICES)
            .where(BID_NOTICES.ID.`in`(ids))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .orderBy(BID_NOTICES.ID.asc())
            .forUpdate()
            .fetch()
    }

    override fun findCurrentCandidates(requirementIds: Collection<Long>): List<IndustryInclusionReconciliationCandidate> {
        val ids = requirementIds.distinct()
        if (ids.isEmpty()) return emptyList()
        return fetchCurrentCandidates(
            BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.`in`(ids),
            limit = null,
            requireRequirementSourceMatch = true,
        )
    }

    override fun findCurrentSourceRequirements(bidNoticeIds: Collection<Long>): List<IndustryInclusionReconciliationCandidate> {
        val ids = bidNoticeIds.distinct()
        if (ids.isEmpty()) return emptyList()
        return fetchCurrentCandidates(
            BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.`in`(ids),
            limit = null,
            requireRequirementSourceMatch = false,
        )
    }

    /** 후보 수를 먼저 제한하고 같은 SQL snapshot에서 게시 전체 원문을 붙여 정상 동시 교체와 손상을 혼동하지 않는다. */
    private fun fetchCurrentCandidates(
        additionalCondition: Condition,
        limit: Int?,
        requireRequirementSourceMatch: Boolean,
    ): List<IndustryInclusionReconciliationCandidate> {
        val representative = BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.SOURCE_PAYLOAD_ID.`as`("publication_source_id")
        val groupSource = BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID.`as`("group_source_id")
        val count = BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.SELECTED_SOURCE_COUNT
        val membership = BID_NOTICE_LICENSE_LIMIT_PUBLICATION_SOURCES
        val raw = BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS
        val query =
            dsl
                .select(
                    BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID,
                    BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID,
                    BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID,
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID,
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.FINAL_INDUSTRY_FINGERPRINT,
                    representative,
                    groupSource,
                    count,
                ).from(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
                .join(BID_NOTICE_LICENSE_LIMIT_GROUPS)
                .on(BID_NOTICE_LICENSE_LIMIT_GROUPS.ID.eq(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID))
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID))
                .join(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
                .on(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID))
                .where(additionalCondition)
                .and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT.isNull)
                .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
                .and(BID_NOTICES.DELETED_AT.isNull)
                .and(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME.eq("HAS_ROWS"))
                .and(
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.SOURCE_PAYLOAD_ID
                        .eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID)
                        .or(
                            DSL.exists(
                                dsl
                                    .selectOne()
                                    .from(membership)
                                    .where(membership.BID_NOTICE_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID))
                                    .and(membership.SOURCE_PAYLOAD_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID)),
                            ),
                        ),
                ).and(
                    if (requireRequirementSourceMatch) {
                        BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID)
                    } else {
                        DSL.noCondition()
                    },
                ).orderBy(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.asc())

        // CTE의 limit은 membership 행 수가 아닌 요구조건 cursor에 적용한다.
        val page = DSL.name("candidate_page").`as`(limit?.let(query::limit) ?: query)
        val requirementId = requireNotNull(page.field(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID))
        val requirementSourceId = requireNotNull(page.field(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID))
        val noticeId = requireNotNull(page.field(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID))
        val runId = requireNotNull(page.field(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID))
        val fingerprint = requireNotNull(page.field(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.FINAL_INDUSTRY_FINGERPRINT))
        val representativeId = requireNotNull(page.field(representative))
        val groupSourceId = requireNotNull(page.field(groupSource))
        val selectedCount = requireNotNull(page.field(count))
        val records =
            dsl
                .with(page)
                .select(page.fields().toList() + listOf(membership.SOURCE_PAYLOAD_ID, raw.COLLECTION_RUN_ID))
                .from(page)
                .leftJoin(membership)
                .on(membership.BID_NOTICE_ID.eq(noticeId))
                .leftJoin(raw)
                .on(raw.ID.eq(membership.SOURCE_PAYLOAD_ID))
                .orderBy(requirementId.asc())
                .fetch()
        val candidates = ArrayList<IndustryInclusionReconciliationCandidate>()
        for (values in records.groupBy { it[requirementId] }.values) {
            val row = values.first()
            require(row[requirementSourceId] == row[groupSourceId]) {
                "업종 요구조건과 소속 그룹의 원문이 일치하지 않습니다."
            }
            val selected =
                publicationSourceReader.validate(
                    requireNotNull(row[noticeId]),
                    requireNotNull(row[representativeId]),
                    requireNotNull(row[runId]),
                    row[selectedCount],
                    values
                        .mapNotNull { member ->
                            member[membership.SOURCE_PAYLOAD_ID]?.let { it to member[raw.COLLECTION_RUN_ID] }
                        }.toMap(),
                )
            candidates +=
                IndustryInclusionReconciliationCandidate(
                    requirementId =
                        row[requirementId]
                            ?: persistenceError("업종 관계 보강 요구조건 id가 없습니다."),
                    sourcePayloadId =
                        row[requirementSourceId]
                            ?: persistenceError("업종 관계 보강 원문 id가 없습니다."),
                    bidNoticeId =
                        row[noticeId]
                            ?: persistenceError("업종 관계 보강 공고 id가 없습니다."),
                    collectionRunId =
                        row[runId]
                            ?: persistenceError("업종 관계 보강 게시 수집 실행 id가 없습니다."),
                    finalIndustryFingerprint = row[fingerprint],
                    publicationSourcePayloadId = requireNotNull(row[representativeId]),
                    selectedSourceCount = selected.recordedCount,
                    selectedSourcePayloadIds = selected.sourcePayloadIds,
                )
        }
        return candidates
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
