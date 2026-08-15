package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationCandidate
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationSelectionPort
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 최신 active 면허제한 요구조건 cursor와 공고 행 잠금을 제공한다. */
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
        return fetchLatestCandidates(cursorCondition, limit)
    }

    /** 신규 Finalizer와 같은 공고번호·차수·id 오름차순으로 잠근다. */
    override fun lockBidNotices(bidNoticeIds: Collection<Long>) {
        val ids = bidNoticeIds.distinct()
        if (ids.isEmpty()) return

        dsl
            .select(BID_NOTICES.ID)
            .from(BID_NOTICES)
            .where(BID_NOTICES.ID.`in`(ids))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .orderBy(BID_NOTICES.BID_NTCE_NO.asc(), BID_NOTICES.BID_NTCE_ORD.asc(), BID_NOTICES.ID.asc())
            .forUpdate()
            .fetch()
    }

    override fun findLatestCandidates(requirementIds: Collection<Long>): List<IndustryInclusionReconciliationCandidate> {
        val ids = requirementIds.distinct()
        if (ids.isEmpty()) return emptyList()
        return fetchLatestCandidates(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.`in`(ids), null)
    }

    private fun fetchLatestCandidates(
        additionalCondition: Condition,
        limit: Int?,
    ): List<IndustryInclusionReconciliationCandidate> {
        val latestGroup = BID_NOTICE_LICENSE_LIMIT_GROUPS.`as`("reconciliation_latest_license_group")
        val latestSourcePayloadId =
            DSL
                .select(DSL.max(latestGroup.SOURCE_PAYLOAD_ID))
                .from(latestGroup)
                .where(latestGroup.BID_NOTICE_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID))
                .and(latestGroup.DELETED_AT.isNull)

        val query =
            dsl
                .select(
                    BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID,
                    BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID,
                    BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID,
                ).from(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
                .join(BID_NOTICE_LICENSE_LIMIT_GROUPS)
                .on(BID_NOTICE_LICENSE_LIMIT_GROUPS.ID.eq(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID))
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID))
                .join(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
                .on(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID))
                .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                .where(additionalCondition)
                .and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT.isNull)
                .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
                .and(BID_NOTICES.DELETED_AT.isNull)
                .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
                .and(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.`in`(
                        NaraSourcePayloadJobStatus.PROCESSED.name,
                        NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name,
                    ),
                ).and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID))
                .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID.eq(latestSourcePayloadId))
                .orderBy(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.asc())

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
                )
        }
        return candidates
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
