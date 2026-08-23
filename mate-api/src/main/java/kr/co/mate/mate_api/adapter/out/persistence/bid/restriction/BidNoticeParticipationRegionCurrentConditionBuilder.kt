package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import org.jooq.Condition
import org.jooq.impl.DSL
import org.springframework.stereotype.Component

/** 공개·Admin 지역 콘텐츠 조건이 같은 current publication relation을 사용하게 한다. */
@Component
class BidNoticeParticipationRegionCurrentConditionBuilder {
    fun codeExists(regionCodes: Set<String>): Condition = currentItemExists(REGIONS.CODE.`in`(regionCodes), joinRegion = true)

    fun keywordExists(keyword: String): Condition =
        "%${escapeLike(keyword)}%".let { pattern ->
            currentItemExists(
                BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.RAW_REGION_NAME
                    .likeIgnoreCase(pattern, LIKE_ESCAPE)
                    .or(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.NORMALIZED_REGION_NAME.likeIgnoreCase(pattern, LIKE_ESCAPE))
                    .or(REGIONS.NAME.likeIgnoreCase(pattern, LIKE_ESCAPE))
                    .or(REGIONS.FULL_NAME.likeIgnoreCase(pattern, LIKE_ESCAPE)),
                joinRegion = true,
            )
        }

    fun mappingStatusExists(statuses: Set<BidNoticeParticipationRegionMappingStatus>): Condition =
        currentItemExists(
            BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.MAPPING_STATUS.`in`(statuses.map { it.name }),
            joinRegion = false,
        )

    fun reviewExists(): Condition =
        mappingStatusExists(
            setOf(
                BidNoticeParticipationRegionMappingStatus.NEEDS_REVIEW,
                BidNoticeParticipationRegionMappingStatus.UNMATCHED,
            ),
        )

    fun itemExists(): Condition = currentItemExists(DSL.trueCondition(), joinRegion = false)

    private fun currentItemExists(
        itemCondition: Condition,
        joinRegion: Boolean,
    ): Condition {
        val from =
            DSL
                .selectOne()
                .from(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS)
                .join(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS)
                .on(
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID
                        .eq(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID),
                )
        val joined =
            if (joinRegion) {
                from
                    .leftJoin(REGIONS)
                    .on(
                        REGIONS.ID
                            .eq(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.REGION_ID)
                            .and(REGIONS.DELETED_AT.isNull),
                    )
            } else {
                from
            }
        val condition =
            BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID
                .eq(BID_NOTICES.ID)
                .and(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME.eq(BidNoticeEnrichmentStatus.HAS_ROWS.name))
                .and(itemCondition)
        return DSL.exists(joined.where(condition))
    }

    private fun escapeLike(value: String): String = value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private companion object {
        const val LIKE_ESCAPE = '\\'
    }
}
