package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeLicenseLimitCompletionPlan
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionPublication
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 검증된 업종 계획을 공식 결과, 표시 목록, 제한 여부, 이번 시도 상태에 같은 트랜잭션으로 반영한다. */
@Repository
class BidNoticeLicenseLimitPublicationStore(
    private val dsl: DSLContext,
) {
    /** 정상 결과만 공식 내용과 제한 여부를 교체하고, 실패·미확정은 이번 시도 상태만 기록한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun store(
        plan: BidNoticeLicenseLimitCompletionPlan,
        completedAt: OffsetDateTime,
    ) {
        validateBeforeFirstWrite(plan)
        val publishTransitions = plan.transitions.filter { it.publication is BidNoticeRestrictionPublication.Publish }
        val publishNoticeIds = publishTransitions.map { it.bidNoticeId }
        upsertPublications(plan, publishTransitions, completedAt)
        replaceCurrentIndustries(plan, publishNoticeIds, completedAt)
        updateRestrictionBooleans(publishTransitions, completedAt)
        upsertCurrentAttempts(plan, completedAt)
    }

    private fun validateBeforeFirstWrite(plan: BidNoticeLicenseLimitCompletionPlan) {
        require(plan.collectionRunId > 0) { "업종 publication run ID는 양수여야 합니다." }
        val transitionIds = plan.transitions.map { it.bidNoticeId }
        require(transitionIds == transitionIds.sorted() && transitionIds.distinct().size == transitionIds.size) {
            "업종 publication 저장 계획은 공고 ID 오름차순의 유일한 계획이어야 합니다."
        }
        require(plan.staleNoticeIds.none { it in transitionIds }) { "stale 공고에는 업종 저장 계획을 만들 수 없습니다." }
        val hasRowsIds =
            plan.transitions
                .filter { it.currentAttemptStatus == BidNoticeEnrichmentStatus.HAS_ROWS }
                .map { it.bidNoticeId }
                .toSet()
        require(plan.sourcePayloadIdByNoticeId.keys == hasRowsIds) { "HAS_ROWS와 source payload 공고 집합이 일치해야 합니다." }
        require(plan.industriesByNoticeId.keys == hasRowsIds && plan.industriesByNoticeId.values.all { it.isNotEmpty() }) {
            "HAS_ROWS와 final industry 공고 집합이 일치해야 합니다."
        }
        require(plan.finalFingerprintByNoticeId.keys == hasRowsIds) { "HAS_ROWS와 fingerprint 공고 집합이 일치해야 합니다." }
    }

    private fun upsertPublications(
        plan: BidNoticeLicenseLimitCompletionPlan,
        transitions: List<kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionTransition>,
        completedAt: OffsetDateTime,
    ) {
        if (transitions.isEmpty()) return
        val queries =
            transitions.map { transition ->
                val publication = transition.publication as BidNoticeRestrictionPublication.Publish
                val sourcePayloadId = plan.sourcePayloadIdByNoticeId[transition.bidNoticeId]
                val finalFingerprint = plan.finalFingerprintByNoticeId[transition.bidNoticeId]
                dsl
                    .insertInto(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID, transition.bidNoticeId)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME, publication.outcome.name)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID, plan.collectionRunId)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.SOURCE_PAYLOAD_ID, sourcePayloadId)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.FINAL_INDUSTRY_FINGERPRINT, finalFingerprint)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.PUBLISHED_AT, completedAt)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.CREATED_AT, completedAt)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.UPDATED_AT, completedAt)
                    .onConflict(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID)
                    .doUpdate()
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME, publication.outcome.name)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID, plan.collectionRunId)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.SOURCE_PAYLOAD_ID, sourcePayloadId)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.FINAL_INDUSTRY_FINGERPRINT, finalFingerprint)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.PUBLISHED_AT, completedAt)
                    .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.UPDATED_AT, completedAt)
            }
        dsl.batch(queries).execute()
    }

    private fun replaceCurrentIndustries(
        plan: BidNoticeLicenseLimitCompletionPlan,
        publishNoticeIds: List<Long>,
        completedAt: OffsetDateTime,
    ) {
        if (publishNoticeIds.isEmpty()) return
        dsl
            .deleteFrom(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES)
            .where(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID.`in`(publishNoticeIds))
            .execute()
        val inserts =
            plan.industriesByNoticeId
                .toSortedMap()
                .flatMap { (bidNoticeId, industries) -> industries.map { bidNoticeId to it } }
                .map { (bidNoticeId, industry) ->
                    dsl
                        .insertInto(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID, bidNoticeId)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_KEY, industry.industryKey)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_ID, industry.industryId)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE, industry.industryCode)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_NAME, industry.industryName)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.MAPPED_TO_MASTER, industry.mappedToMaster)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.REFERENCE_STATUS, industry.referenceStatus.name)
                        .set(
                            BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.FROM_NOTICE_API,
                            BidNoticeIndustrySource.NOTICE_API in industry.sources,
                        ).set(
                            BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.FROM_INDUSTRY_MASTER,
                            BidNoticeIndustrySource.INDUSTRY_MASTER in industry.sources,
                        ).set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.DISPLAY_ORDER, industry.displayOrder)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.CREATED_AT, completedAt)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.UPDATED_AT, completedAt)
                }
        if (inserts.isNotEmpty()) dsl.batch(inserts).execute()
    }

    private fun updateRestrictionBooleans(
        transitions: List<kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionTransition>,
        completedAt: OffsetDateTime,
    ) {
        if (transitions.isEmpty()) return
        dsl
            .batch(
                transitions.map { transition ->
                    dsl
                        .update(BID_NOTICES)
                        .set(BID_NOTICES.IS_INDUSTRY_RESTRICTED, transition.publication.isRestricted)
                        .set(BID_NOTICES.UPDATED_AT, completedAt)
                        .where(BID_NOTICES.ID.eq(transition.bidNoticeId))
                },
            ).execute()
    }

    private fun upsertCurrentAttempts(
        plan: BidNoticeLicenseLimitCompletionPlan,
        completedAt: OffsetDateTime,
    ) {
        if (plan.transitions.isEmpty()) return
        val queries =
            plan.transitions.map { transition ->
                val errorMessage =
                    if (transition.currentAttemptStatus.isPreserveAttempt()) {
                        plan.errorMessages.getValue(transition.bidNoticeId)
                    } else {
                        null
                    }
                val sourcePayloadId =
                    if (transition.currentAttemptStatus == BidNoticeEnrichmentStatus.HAS_ROWS) {
                        plan.sourcePayloadIdByNoticeId.getValue(transition.bidNoticeId)
                    } else {
                        null
                    }
                dsl
                    .insertInto(BID_NOTICE_ENRICHMENT_STATUSES)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID, transition.bidNoticeId)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE, BidNoticeEnrichmentType.LICENSE_LIMIT.name)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.STATUS, transition.currentAttemptStatus.name)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID, plan.collectionRunId)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.SOURCE_PAYLOAD_ID, sourcePayloadId)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.PROCESSED_AT, completedAt)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.ERROR_MESSAGE, errorMessage)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.CREATED_AT, completedAt)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.UPDATED_AT, completedAt)
                    .onConflict(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID, BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE)
                    .where(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull)
                    .doUpdate()
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.STATUS, transition.currentAttemptStatus.name)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID, plan.collectionRunId)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.SOURCE_PAYLOAD_ID, sourcePayloadId)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.PROCESSED_AT, completedAt)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.ERROR_MESSAGE, errorMessage)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.UPDATED_AT, completedAt)
            }
        dsl.batch(queries).execute()
    }

    private fun BidNoticeEnrichmentStatus.isPreserveAttempt(): Boolean =
        this == BidNoticeEnrichmentStatus.FETCH_FAILED || this == BidNoticeEnrichmentStatus.UNKNOWN
}
