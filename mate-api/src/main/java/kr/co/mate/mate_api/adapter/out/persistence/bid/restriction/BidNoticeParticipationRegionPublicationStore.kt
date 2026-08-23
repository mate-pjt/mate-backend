package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeParticipationRegionCompletionPlan
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionPublication
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 검증 완료된 지역 제한 계획을 outer completion transaction 안에서 batch 저장한다. */
@Repository
class BidNoticeParticipationRegionPublicationStore(
    private val dsl: DSLContext,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun store(
        plan: BidNoticeParticipationRegionCompletionPlan,
        completedAt: OffsetDateTime,
    ) {
        validateBeforeFirstWrite(plan)
        val publishTransitions =
            plan.transitions.filter { it.publication is BidNoticeRestrictionPublication.Publish }
        val publishNoticeIds = publishTransitions.map { it.bidNoticeId }

        upsertPublications(plan.collectionRunId, publishTransitions, completedAt)
        replaceCurrentItems(plan, publishNoticeIds, completedAt)
        updateRestrictionBooleans(publishTransitions, completedAt)
        upsertCurrentAttempts(plan, completedAt)
    }

    private fun validateBeforeFirstWrite(plan: BidNoticeParticipationRegionCompletionPlan) {
        require(plan.collectionRunId > 0) { "지역 publication collection run ID는 양수여야 합니다." }
        val transitionNoticeIds = plan.transitions.map { it.bidNoticeId }
        require(transitionNoticeIds == transitionNoticeIds.sorted()) { "지역 publication 계획은 공고 ID 오름차순이어야 합니다." }
        require(transitionNoticeIds.distinct().size == transitionNoticeIds.size) { "공고별 지역 publication 계획은 하나여야 합니다." }
        require(plan.staleNoticeIds.none { it in transitionNoticeIds }) { "stale 공고에는 저장 계획을 만들 수 없습니다." }
        val hasRowsNoticeIds =
            plan.transitions
                .filter { it.currentAttemptStatus == BidNoticeEnrichmentStatus.HAS_ROWS }
                .map { it.bidNoticeId }
                .toSet()
        require(plan.itemsByNoticeId.keys == hasRowsNoticeIds) { "HAS_ROWS 계획과 current item 공고 집합이 일치해야 합니다." }
        require(plan.itemsByNoticeId.values.all { it.isNotEmpty() }) { "HAS_ROWS 계획에는 current item이 필요합니다." }
    }

    private fun upsertPublications(
        collectionRunId: Long,
        transitions: List<kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionTransition>,
        completedAt: OffsetDateTime,
    ) {
        if (transitions.isEmpty()) return
        val queries =
            transitions.map { transition ->
                val publication = transition.publication as BidNoticeRestrictionPublication.Publish
                dsl
                    .insertInto(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS)
                    .set(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID, transition.bidNoticeId)
                    .set(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME, publication.outcome.name)
                    .set(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.COLLECTION_RUN_ID, collectionRunId)
                    .set(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.PUBLISHED_AT, completedAt)
                    .set(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.CREATED_AT, completedAt)
                    .set(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.UPDATED_AT, completedAt)
                    .onConflict(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID)
                    .doUpdate()
                    .set(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME, publication.outcome.name)
                    .set(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.COLLECTION_RUN_ID, collectionRunId)
                    .set(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.PUBLISHED_AT, completedAt)
                    .set(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.UPDATED_AT, completedAt)
            }
        dsl.batch(queries).execute()
    }

    private fun replaceCurrentItems(
        plan: BidNoticeParticipationRegionCompletionPlan,
        publishNoticeIds: List<Long>,
        completedAt: OffsetDateTime,
    ) {
        if (publishNoticeIds.isEmpty()) return
        dsl
            .deleteFrom(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS)
            .where(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID.`in`(publishNoticeIds))
            .execute()

        val insertQueries =
            plan.itemsByNoticeId
                .toSortedMap()
                .values
                .flatten()
                .map { item ->
                    dsl
                        .insertInto(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS)
                        .set(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID, item.bidNoticeId)
                        .set(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.REGION_ID, item.regionId)
                        .set(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.SOURCE_PAYLOAD_ID, item.sourcePayloadId)
                        .set(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.RAW_REGION_NAME, item.rawRegionName)
                        .set(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.NORMALIZED_REGION_NAME, item.normalizedRegionName)
                        .set(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.MAPPING_STATUS, item.mappingStatus.name)
                        .set(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.LIMIT_SEQUENCE_NO, item.limitSequenceNo)
                        .set(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.DISPLAY_ORDER, item.displayOrder)
                        .set(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.CREATED_AT, completedAt)
                        .set(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.UPDATED_AT, completedAt)
                }
        if (insertQueries.isNotEmpty()) dsl.batch(insertQueries).execute()
    }

    private fun updateRestrictionBooleans(
        transitions: List<kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionTransition>,
        completedAt: OffsetDateTime,
    ) {
        if (transitions.isEmpty()) return
        val queries =
            transitions.map { transition ->
                dsl
                    .update(BID_NOTICES)
                    .set(BID_NOTICES.IS_LOCAL_RESTRICTED, transition.publication.isRestricted)
                    .set(BID_NOTICES.UPDATED_AT, completedAt)
                    .where(BID_NOTICES.ID.eq(transition.bidNoticeId))
            }
        dsl.batch(queries).execute()
    }

    private fun upsertCurrentAttempts(
        plan: BidNoticeParticipationRegionCompletionPlan,
        completedAt: OffsetDateTime,
    ) {
        if (plan.transitions.isEmpty()) return
        val queries =
            plan.transitions.map { transition ->
                val errorMessage =
                    when (transition.currentAttemptStatus) {
                        BidNoticeEnrichmentStatus.FETCH_FAILED,
                        BidNoticeEnrichmentStatus.UNKNOWN,
                        -> plan.errorMessages.getValue(transition.bidNoticeId)
                        else -> null
                    }
                dsl
                    .insertInto(BID_NOTICE_ENRICHMENT_STATUSES)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID, transition.bidNoticeId)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE, BidNoticeEnrichmentType.PARTICIPATION_REGION.name)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.STATUS, transition.currentAttemptStatus.name)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID, plan.collectionRunId)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.SOURCE_PAYLOAD_ID, null as Long?)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.PROCESSED_AT, completedAt)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.ERROR_MESSAGE, errorMessage)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.CREATED_AT, completedAt)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.UPDATED_AT, completedAt)
                    .onConflict(
                        BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID,
                        BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE,
                    ).where(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull)
                    .doUpdate()
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.STATUS, transition.currentAttemptStatus.name)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID, plan.collectionRunId)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.SOURCE_PAYLOAD_ID, null as Long?)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.PROCESSED_AT, completedAt)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.ERROR_MESSAGE, errorMessage)
                    .set(BID_NOTICE_ENRICHMENT_STATUSES.UPDATED_AT, completedAt)
            }
        dsl.batch(queries).execute()
    }
}
