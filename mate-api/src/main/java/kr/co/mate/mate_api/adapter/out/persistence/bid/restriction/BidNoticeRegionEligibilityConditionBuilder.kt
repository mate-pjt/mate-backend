package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeIdMatch
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGION_SEARCH_MAPPINGS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 선택 지역에서 참가할 수 있는 공고인지 마지막 정상 지역 목록으로 판정한다. */
@Component
class BidNoticeRegionEligibilityConditionBuilder(
    private val dsl: DSLContext,
) {
    /**
     * 지역 제한 없음 포함 여부와 지역 일치 여부를 목록 조건으로 만든다.
     *
     * 선택 지역과 맞는 지역 ID를 먼저 조회해 값으로 넣는다. 하위 조회로 두면 PostgreSQL이 맞는 공고 수를 어림하지 못해 지역 표 전체를 읽는다.
     */
    internal fun eligible(
        regionCodes: Set<String>,
        regionOnly: Boolean,
        requestedAt: OffsetDateTime,
        match: BidNoticeIdMatch,
    ): Condition {
        if (regionCodes.isEmpty()) return DSL.noCondition()
        val regionIds = matchingRegionIds(regionCodes, requestedAt)
        // 선택할 수 있는 지역은 자기 자신과도 맞으므로, 맞는 지역이 없으면 요청한 지역이 모두 없거나 선택할 수 없는 지역이다.
        if (regionIds.isEmpty()) return DSL.falseCondition()
        val restrictedMatch = restrictedTo(regionIds, match)
        return if (regionOnly) restrictedMatch else unrestricted(match).or(restrictedMatch)
    }

    /** 선택 지역의 자신·상위·하위 지역과, 현재 승인되어 자동 적용되는 이력 지역의 ID를 찾는다. */
    private fun matchingRegionIds(
        regionCodes: Set<String>,
        requestedAt: OffsetDateTime,
    ): Set<Long> {
        val noticeRegion = REGIONS.`as`("notice_region")
        val selectedRegion = REGIONS.`as`("selected_region")
        val requestedDate = requestedAt.toLocalDate()
        val hierarchy =
            dsl
                .select(noticeRegion.ID)
                .from(noticeRegion)
                .join(selectedRegion)
                .on(
                    noticeRegion.ID
                        .eq(selectedRegion.ID)
                        .or(noticeRegion.PARENT_ID.eq(selectedRegion.ID))
                        .or(selectedRegion.PARENT_ID.eq(noticeRegion.ID)),
                ).where(selectedRegion.CODE.`in`(regionCodes))
                .and(selectedRegion.IS_ACTIVE.isTrue)
                .and(selectedRegion.DELETED_AT.isNull)
                .and(noticeRegion.IS_ACTIVE.isTrue)
                .and(noticeRegion.DELETED_AT.isNull)
        val approvedMappings =
            dsl
                .select(noticeRegion.ID)
                .from(noticeRegion)
                .join(REGION_SEARCH_MAPPINGS)
                .on(
                    noticeRegion.ID
                        .eq(REGION_SEARCH_MAPPINGS.TARGET_REGION_ID)
                        .or(
                            REGION_SEARCH_MAPPINGS.INCLUDE_DESCENDANTS
                                .isTrue
                                .and(noticeRegion.PARENT_ID.eq(REGION_SEARCH_MAPPINGS.TARGET_REGION_ID)),
                        ),
                ).join(selectedRegion)
                .on(selectedRegion.ID.eq(REGION_SEARCH_MAPPINGS.SEARCH_REGION_ID))
                .where(selectedRegion.CODE.`in`(regionCodes))
                .and(selectedRegion.IS_ACTIVE.isTrue)
                .and(selectedRegion.DELETED_AT.isNull)
                .and(REGION_SEARCH_MAPPINGS.REVIEW_STATUS.eq("APPROVED"))
                .and(REGION_SEARCH_MAPPINGS.AUTO_APPLY.isTrue)
                .and(REGION_SEARCH_MAPPINGS.DELETED_AT.isNull)
                .and(REGION_SEARCH_MAPPINGS.VALID_FROM.isNull.or(REGION_SEARCH_MAPPINGS.VALID_FROM.le(requestedDate)))
                .and(REGION_SEARCH_MAPPINGS.VALID_TO.isNull.or(REGION_SEARCH_MAPPINGS.VALID_TO.ge(requestedDate)))
        return hierarchy.union(approvedMappings).fetch { requireNotNull(it.value1()) }.toSortedSet()
    }

    /** 마지막 정상 수집에서 맞는 지역으로 제한된 공고인지 확인한다. */
    private fun restrictedTo(
        regionIds: Set<Long>,
        match: BidNoticeIdMatch,
    ): Condition =
        match.condition(
            BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID,
            BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME
                .eq(BidNoticeEnrichmentStatus.HAS_ROWS.name)
                .and(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.REGION_ID.`in`(regionIds)),
            BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS
                .join(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS)
                .on(
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID
                        .eq(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID),
                ),
        )

    /** 마지막 정상 수집 결과가 지역 제한 없음으로 발행된 공고인지 확인한다. */
    private fun unrestricted(match: BidNoticeIdMatch): Condition =
        match.condition(
            BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID,
            BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME.eq(BidNoticeEnrichmentStatus.NO_ROWS.name),
            BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS,
        )
}
