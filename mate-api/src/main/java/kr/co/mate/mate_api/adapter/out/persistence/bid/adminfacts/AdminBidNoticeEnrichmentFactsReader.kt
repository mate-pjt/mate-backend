package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGIONS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 보강 상태와 참가가능지역 매핑 검토 facts를 읽는다. */
@Component
internal class AdminBidNoticeEnrichmentFactsReader(
    private val dsl: DSLContext,
) {
    fun read(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticeEnrichmentFacts> {
        val statuses = findStatuses(bidNoticeIds)
        val reviewCounts = findRegionMappingReviewCounts(bidNoticeIds)
        return bidNoticeIds.associateWith { bidNoticeId ->
            val noticeStatuses = statuses[bidNoticeId].orEmpty()
            AdminBidNoticeEnrichmentFacts(
                participationRegionStatus = noticeStatuses[PARTICIPATION_REGION]?.status,
                licenseLimitStatus = noticeStatuses[LICENSE_LIMIT]?.status,
                regionMappingReviewCount = reviewCounts[bidNoticeId] ?: 0,
                lastEnrichedAt = noticeStatuses.values.maxOfOrNull { it.updatedAt },
                participationRegionCollectionRunId = noticeStatuses[PARTICIPATION_REGION]?.collectionRunId,
                participationRegionProcessedAt = noticeStatuses[PARTICIPATION_REGION]?.processedAt,
                licenseLimitCollectionRunId = noticeStatuses[LICENSE_LIMIT]?.collectionRunId,
                licenseLimitProcessedAt = noticeStatuses[LICENSE_LIMIT]?.processedAt,
            )
        }
    }

    private fun findStatuses(bidNoticeIds: Set<Long>): Map<Long, Map<String, EnrichmentStatusFacts>> {
        val effectiveUpdatedAt =
            DSL.coalesce(
                BID_NOTICE_ENRICHMENT_STATUSES.PROCESSED_AT,
                BID_NOTICE_ENRICHMENT_STATUSES.UPDATED_AT,
            )
        return dsl
            .select(
                BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID,
                BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE,
                BID_NOTICE_ENRICHMENT_STATUSES.STATUS,
                BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID,
                BID_NOTICE_ENRICHMENT_STATUSES.PROCESSED_AT,
                effectiveUpdatedAt,
            ).from(BID_NOTICE_ENRICHMENT_STATUSES)
            .where(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull)
            .fetchGroups {
                requiredAdminFact(it[BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID], "보강 공고 ID가 없습니다.")
            }.mapValues { (_, rows) ->
                rows.associate {
                    val type = requiredAdminFact(it[BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE], "보강 유형이 없습니다.")
                    type to
                        EnrichmentStatusFacts(
                            status = adminFactEnum(requiredAdminFact(it[BID_NOTICE_ENRICHMENT_STATUSES.STATUS], "보강 상태가 없습니다.")),
                            collectionRunId = it[BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID],
                            processedAt = it[BID_NOTICE_ENRICHMENT_STATUSES.PROCESSED_AT],
                            updatedAt = requiredAdminFact(it[effectiveUpdatedAt], "보강 수정시각이 없습니다."),
                        )
                }
            }
    }

    private fun findRegionMappingReviewCounts(bidNoticeIds: Set<Long>): Map<Long, Int> {
        val count = DSL.count()
        return dsl
            .select(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID, count)
            .from(BID_NOTICE_PARTICIPATION_REGIONS)
            .where(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_PARTICIPATION_REGIONS.MAPPING_STATUS.`in`("NEEDS_REVIEW", "UNMATCHED"))
            .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
            .groupBy(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID)
            .fetchMap(
                { requiredAdminFact(it[BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID], "지역 공고 ID가 없습니다.") },
                { requiredAdminFact(it[count], "지역 검토 건수가 없습니다.") },
            )
    }

    private data class EnrichmentStatusFacts(
        val status: BidNoticeEnrichmentStatus,
        val collectionRunId: Long?,
        val processedAt: OffsetDateTime?,
        val updatedAt: OffsetDateTime,
    )

    private companion object {
        const val LICENSE_LIMIT = "LICENSE_LIMIT"
        const val PARTICIPATION_REGION = "PARTICIPATION_REGION"
    }
}

internal data class AdminBidNoticeEnrichmentFacts(
    val participationRegionStatus: BidNoticeEnrichmentStatus?,
    val licenseLimitStatus: BidNoticeEnrichmentStatus?,
    val regionMappingReviewCount: Int,
    val lastEnrichedAt: OffsetDateTime?,
    val participationRegionCollectionRunId: Long? = null,
    val participationRegionProcessedAt: OffsetDateTime? = null,
    val licenseLimitCollectionRunId: Long? = null,
    val licenseLimitProcessedAt: OffsetDateTime? = null,
)
