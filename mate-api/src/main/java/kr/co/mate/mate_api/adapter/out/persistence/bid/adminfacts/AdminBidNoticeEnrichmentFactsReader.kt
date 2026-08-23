package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 관리자 화면에 필요한 이번 수집 상태, 마지막 정상 게시 정보, 지역 매핑 검토 건수를 읽는다. */
@Component
internal class AdminBidNoticeEnrichmentFactsReader(
    private val dsl: DSLContext,
) {
    /** 공고 집합의 현재 시도 상태와 마지막 정상 지역·업종 게시 실행을 각각 분리해 반환한다. */
    fun read(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticeEnrichmentFacts> {
        val statuses = findStatuses(bidNoticeIds)
        val regionPublications = findRegionPublications(bidNoticeIds)
        val licensePublications = findLicensePublications(bidNoticeIds)
        val reviewCounts = findRegionMappingReviewCounts(bidNoticeIds)
        return bidNoticeIds.associateWith { bidNoticeId ->
            val noticeStatuses = statuses[bidNoticeId].orEmpty()
            AdminBidNoticeEnrichmentFacts(
                participationRegionStatus = noticeStatuses[PARTICIPATION_REGION]?.status,
                licenseLimitStatus = noticeStatuses[LICENSE_LIMIT]?.status,
                regionMappingReviewCount = reviewCounts[bidNoticeId] ?: 0,
                lastEnrichedAt = noticeStatuses.values.maxOfOrNull { it.updatedAt },
                participationRegionPublicationRunId = regionPublications[bidNoticeId]?.collectionRunId,
                participationRegionLastSuccessfulAt = regionPublications[bidNoticeId]?.publishedAt,
                licenseLimitPublicationRunId = licensePublications[bidNoticeId]?.collectionRunId,
                licenseLimitLastSuccessfulAt = licensePublications[bidNoticeId]?.publishedAt,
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
            .select(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID, count)
            .from(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS)
            .join(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS)
            .on(
                BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID
                    .eq(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID),
            ).where(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME.eq(BidNoticeEnrichmentStatus.HAS_ROWS.name))
            .and(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.MAPPING_STATUS.`in`("NEEDS_REVIEW", "UNMATCHED"))
            .groupBy(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID)
            .fetchMap(
                { requiredAdminFact(it[BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID], "지역 공고 ID가 없습니다.") },
                { requiredAdminFact(it[count], "지역 검토 건수가 없습니다.") },
            )
    }

    private fun findRegionPublications(bidNoticeIds: Set<Long>): Map<Long, RegionPublicationFacts> =
        dsl
            .select(
                BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID,
                BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.COLLECTION_RUN_ID,
                BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.PUBLISHED_AT,
            ).from(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS)
            .where(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .fetchMap(
                { requiredAdminFact(it[BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID], "지역 publication 공고 ID가 없습니다.") },
                {
                    RegionPublicationFacts(
                        collectionRunId =
                            requiredAdminFact(
                                it[BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.COLLECTION_RUN_ID],
                                "지역 publication run ID가 없습니다.",
                            ),
                        publishedAt =
                            requiredAdminFact(
                                it[BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.PUBLISHED_AT],
                                "지역 publication 성공 시각이 없습니다.",
                            ),
                    )
                },
            )

    private data class RegionPublicationFacts(
        val collectionRunId: Long,
        val publishedAt: OffsetDateTime,
    )

    private fun findLicensePublications(bidNoticeIds: Set<Long>): Map<Long, LicensePublicationFacts> =
        dsl
            .select(
                BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID,
                BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID,
                BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.PUBLISHED_AT,
            ).from(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
            .where(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .fetchMap(
                { requiredAdminFact(it[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID], "업종 publication 공고 ID가 없습니다.") },
                {
                    LicensePublicationFacts(
                        collectionRunId =
                            requiredAdminFact(
                                it[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID],
                                "업종 publication run ID가 없습니다.",
                            ),
                        publishedAt =
                            requiredAdminFact(
                                it[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.PUBLISHED_AT],
                                "업종 publication 성공 시각이 없습니다.",
                            ),
                    )
                },
            )

    private data class LicensePublicationFacts(
        val collectionRunId: Long,
        val publishedAt: OffsetDateTime,
    )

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
    val participationRegionPublicationRunId: Long? = null,
    val participationRegionLastSuccessfulAt: OffsetDateTime? = null,
    val licenseLimitPublicationRunId: Long? = null,
    val licenseLimitLastSuccessfulAt: OffsetDateTime? = null,
)
