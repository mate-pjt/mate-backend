package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationCandidate
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationSelectionPort
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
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

    private fun fetchCurrentCandidates(
        additionalCondition: Condition,
        limit: Int?,
        requireRequirementSourceMatch: Boolean,
    ): List<IndustryInclusionReconciliationCandidate> {
        val query =
            dsl
                .select(
                    BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID,
                    BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID,
                    BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID,
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID,
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.FINAL_INDUSTRY_FINGERPRINT,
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
                .and(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.SOURCE_PAYLOAD_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID))
                .and(
                    if (requireRequirementSourceMatch) {
                        BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID)
                    } else {
                        DSL.noCondition()
                    },
                ).orderBy(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.asc())

        val records = limit?.let(query::limit)?.fetch() ?: query.fetch()
        val candidates = ArrayList<IndustryInclusionReconciliationCandidate>(records.size)
        for (row in records) {
            candidates +=
                IndustryInclusionReconciliationCandidate(
                    requirementId =
                        row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID]
                            ?: persistenceError("업종 관계 보강 요구조건 id가 없습니다."),
                    sourcePayloadId =
                        row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID]
                            ?: persistenceError("업종 관계 보강 원문 id가 없습니다."),
                    bidNoticeId =
                        row[BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID]
                            ?: persistenceError("업종 관계 보강 공고 id가 없습니다."),
                    collectionRunId =
                        row[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID]
                            ?: persistenceError("업종 관계 보강 게시 수집 실행 id가 없습니다."),
                    finalIndustryFingerprint = row[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.FINAL_INDUSTRY_FINGERPRINT],
                )
        }
        return candidates
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
