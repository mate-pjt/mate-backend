package kr.co.mate.mate_api.adapter.out.persistence.bid.purchaseitem

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemTargetOutcome
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import kr.co.mate.mate_api.adapter.out.persistence.bid.persistenceFactEnum as adminFactEnum
import kr.co.mate.mate_api.adapter.out.persistence.bid.requiredPersistenceFact as requiredAdminFact

/** 구매품목 section의 공식 상태와 마지막 source Job을 현재 facts로 변환한다. */
@Component
internal class BidNoticePurchaseItemCollectionFactsReader(
    private val dsl: DSLContext,
) {
    fun read(bidNoticeIds: Set<Long>): Map<Long, BidNoticePurchaseItemCollectionFacts> {
        val sectionRows =
            dsl
                .select(
                    BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.BID_NOTICE_ID,
                    BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.STATUS,
                    BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_TARGET_ID,
                    BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_SOURCE_VERSION_AT,
                    BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.LAST_SUCCESSFUL_COLLECTED_AT,
                    BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.LAST_ATTEMPTED_AT,
                    BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.UPDATED_AT,
                ).from(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES)
                .where(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.BID_NOTICE_ID.`in`(bidNoticeIds))
                .fetch()
                .associate { row ->
                    val bidNoticeId = requiredAdminFact(row[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.BID_NOTICE_ID], "구매품목 공고 ID가 없습니다.")
                    bidNoticeId to
                        PurchaseSectionFacts(
                            status =
                                adminFactEnum(
                                    requiredAdminFact(row[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.STATUS], "구매품목 상태가 없습니다."),
                                ),
                            appliedTargetId =
                                requiredAdminFact(
                                    row[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_TARGET_ID],
                                    "구매품목 적용 target이 없습니다.",
                                ),
                            sourceVersionAt = row[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_SOURCE_VERSION_AT],
                            lastSuccessfulAt = row[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.LAST_SUCCESSFUL_COLLECTED_AT],
                            lastAttemptedAt =
                                requiredAdminFact(
                                    row[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.LAST_ATTEMPTED_AT],
                                    "구매품목 시도시각이 없습니다.",
                                ),
                            updatedAt = requiredAdminFact(row[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.UPDATED_AT], "구매품목 수정시각이 없습니다."),
                        )
                }
        val targets = findLatestTargets(bidNoticeIds)
        val jobByTarget = findLastJobStatuses(targets.values.map(LatestPurchaseTargetFacts::id).toSet())
        return (sectionRows.keys + targets.keys).associateWith { bidNoticeId ->
            val section = sectionRows[bidNoticeId]
            val target = targets[bidNoticeId]
            val jobStatus = target?.id?.let(jobByTarget::get)
            BidNoticePurchaseItemCollectionFacts(
                hasCurrentFailure =
                    target?.outcome == BidNoticePurchaseItemTargetOutcome.EXTERNAL_FAILED ||
                        section?.status == BidNoticeEnrichmentStatus.FETCH_FAILED,
                latestTargetCollectionRunId = target?.collectionRunId,
                lastSourceJobStatus = jobStatus,
                collectionFacts =
                    BidNoticeSectionCollectionFacts(
                        requestExists = target != null,
                        sourceJobStatus = jobStatus,
                        contentStatus = section?.status,
                        currentAttemptHasExternalFailure = target?.outcome == BidNoticePurchaseItemTargetOutcome.EXTERNAL_FAILED,
                        currentAttemptMatchesContent = target != null && target.id == section?.appliedTargetId,
                        lastAttemptedAt = target?.attemptedAt ?: section?.lastAttemptedAt,
                        lastSuccessfulAt = section?.lastSuccessfulAt,
                        sourceVersionAt = section?.sourceVersionAt,
                    ),
                updatedAt = section?.updatedAt,
            )
        }
    }

    private fun findLatestTargets(bidNoticeIds: Set<Long>): Map<Long, LatestPurchaseTargetFacts> =
        dsl
            .select(
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID,
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID,
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID,
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME,
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.RESOLVED_AT,
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.CREATED_AT,
            ).distinctOn(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID)
            .from(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
            .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .orderBy(
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID,
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID.desc(),
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.desc(),
            ).fetchMap(
                { requiredAdminFact(it[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID], "구매품목 target 공고 ID가 없습니다.") },
                {
                    LatestPurchaseTargetFacts(
                        id = requiredAdminFact(it[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID], "구매품목 target ID가 없습니다."),
                        collectionRunId =
                            requiredAdminFact(
                                it[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID],
                                "구매품목 target Run ID가 없습니다.",
                            ),
                        outcome =
                            adminFactEnum(
                                requiredAdminFact(it[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME], "구매품목 target outcome이 없습니다."),
                            ),
                        attemptedAt =
                            it[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.RESOLVED_AT]
                                ?: requiredAdminFact(
                                    it[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.CREATED_AT],
                                    "구매품목 target 생성시각이 없습니다.",
                                ),
                    )
                },
            )

    private fun findLastJobStatuses(targetIds: Set<Long>): Map<Long, NaraSourcePayloadJobStatus> {
        if (targetIds.isEmpty()) return emptyMap()
        return dsl
            .select(
                BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
            ).distinctOn(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID)
            .from(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS)
            .join(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS)
            .on(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.SOURCE_PAYLOAD_ID))
            .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .where(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID.`in`(targetIds))
            .and(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID.asc(),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.UPDATED_AT.desc(),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.desc(),
            ).fetchMap(
                { requiredAdminFact(it[BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID], "구매품목 target ID가 없습니다.") },
                {
                    adminFactEnum<NaraSourcePayloadJobStatus>(
                        requiredAdminFact(it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "구매품목 Job 상태가 없습니다."),
                    )
                },
            )
    }
}

/** 최신 구매품목 target 식별자와 source Job, 공식 section 상태를 묶은 persistence 조회 결과다. */
internal data class BidNoticePurchaseItemCollectionFacts(
    val hasCurrentFailure: Boolean,
    val latestTargetCollectionRunId: Long?,
    val lastSourceJobStatus: NaraSourcePayloadJobStatus?,
    val collectionFacts: BidNoticeSectionCollectionFacts,
    val updatedAt: OffsetDateTime?,
)

private data class PurchaseSectionFacts(
    val status: BidNoticeEnrichmentStatus,
    val appliedTargetId: Long,
    val sourceVersionAt: OffsetDateTime?,
    val lastSuccessfulAt: OffsetDateTime?,
    val lastAttemptedAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

private data class LatestPurchaseTargetFacts(
    val id: Long,
    val collectionRunId: Long,
    val outcome: BidNoticePurchaseItemTargetOutcome,
    val attemptedAt: OffsetDateTime,
)
