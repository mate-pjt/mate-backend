package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGION_SEARCH_MAPPINGS
import org.jooq.Condition
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 선택 지역에서 참가할 수 있는 공고인지 마지막 정상 지역 목록으로 판정한다. */
@Component
class BidNoticeRegionEligibilityConditionBuilder {
    /** 지역 제한 없음 포함 여부와 지역 일치 여부를 목록 조건으로 만든다. */
    fun eligible(
        regionCodes: Set<String>,
        regionOnly: Boolean,
        requestedAt: OffsetDateTime,
    ): Condition {
        if (regionCodes.isEmpty()) return DSL.noCondition()
        val selectedRegionExists = activeRegionCodeExists(regionCodes)
        val restrictedMatch = restrictedRegionMatches(regionCodes, requestedAt)
        val eligibleNotice = if (regionOnly) restrictedMatch else unrestricted().or(restrictedMatch)
        return selectedRegionExists.and(eligibleNotice)
    }

    /** 요청 code 중 현재 선택할 수 있는 지역이 실제로 하나 이상 있는지 확인한다. */
    private fun activeRegionCodeExists(regionCodes: Set<String>): Condition {
        val selectedRegion = REGIONS.`as`("active_selected_region")
        return DSL.exists(
            DSL
                .selectOne()
                .from(selectedRegion)
                .where(selectedRegion.CODE.`in`(regionCodes))
                .and(selectedRegion.IS_ACTIVE.isTrue)
                .and(selectedRegion.DELETED_AT.isNull),
        )
    }

    /** 선택 지역의 상위·하위 또는 승인된 이력 지역에 공고 제한이 있는지 확인한다. */
    private fun restrictedRegionMatches(
        regionCodes: Set<String>,
        requestedAt: OffsetDateTime,
    ): Condition {
        val noticeRegion = REGIONS.`as`("notice_region")
        val selectedRegion = REGIONS.`as`("selected_region")
        val directHierarchyMatch =
            DSL.exists(
                DSL
                    .selectOne()
                    .from(selectedRegion)
                    .where(selectedRegion.CODE.`in`(regionCodes))
                    .and(selectedRegion.IS_ACTIVE.isTrue)
                    .and(selectedRegion.DELETED_AT.isNull)
                    .and(noticeRegion.IS_ACTIVE.isTrue)
                    .and(noticeRegion.DELETED_AT.isNull)
                    .and(
                        noticeRegion.ID
                            .eq(selectedRegion.ID)
                            .or(noticeRegion.PARENT_ID.eq(selectedRegion.ID))
                            .or(selectedRegion.PARENT_ID.eq(noticeRegion.ID)),
                    ),
            )
        val approvedMappedMatch = approvedMappedRegionMatches(regionCodes, noticeRegion.ID, noticeRegion.PARENT_ID, requestedAt)

        return DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS)
                .join(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS)
                .on(
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID
                        .eq(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID),
                ).join(noticeRegion)
                .on(noticeRegion.ID.eq(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.REGION_ID))
                .where(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME.eq(BidNoticeEnrichmentStatus.HAS_ROWS.name))
                .and(directHierarchyMatch.or(approvedMappedMatch)),
        )
    }

    /** 현재 승인되어 자동 적용되는 지역 이력만 선택 지역의 검색 범위에 포함한다. */
    private fun approvedMappedRegionMatches(
        regionCodes: Set<String>,
        noticeRegionId: Field<Long?>,
        noticeParentId: Field<Long?>,
        requestedAt: OffsetDateTime,
    ): Condition {
        val selectedRegion = REGIONS.`as`("mapped_selected_region")
        val requestedDate = requestedAt.toLocalDate()
        return DSL.exists(
            DSL
                .selectOne()
                .from(REGION_SEARCH_MAPPINGS)
                .join(selectedRegion)
                .on(selectedRegion.ID.eq(REGION_SEARCH_MAPPINGS.SEARCH_REGION_ID))
                .where(selectedRegion.CODE.`in`(regionCodes))
                .and(selectedRegion.IS_ACTIVE.isTrue)
                .and(selectedRegion.DELETED_AT.isNull)
                .and(REGION_SEARCH_MAPPINGS.REVIEW_STATUS.eq("APPROVED"))
                .and(REGION_SEARCH_MAPPINGS.AUTO_APPLY.isTrue)
                .and(REGION_SEARCH_MAPPINGS.DELETED_AT.isNull)
                .and(REGION_SEARCH_MAPPINGS.VALID_FROM.isNull.or(REGION_SEARCH_MAPPINGS.VALID_FROM.le(requestedDate)))
                .and(REGION_SEARCH_MAPPINGS.VALID_TO.isNull.or(REGION_SEARCH_MAPPINGS.VALID_TO.ge(requestedDate)))
                .and(
                    noticeRegionId
                        .eq(REGION_SEARCH_MAPPINGS.TARGET_REGION_ID)
                        .or(
                            REGION_SEARCH_MAPPINGS.INCLUDE_DESCENDANTS
                                .isTrue
                                .and(noticeParentId.eq(REGION_SEARCH_MAPPINGS.TARGET_REGION_ID)),
                        ),
                ),
        )
    }

    /** 마지막 정상 수집 결과가 지역 제한 없음으로 발행된 공고인지 확인한다. */
    private fun unrestricted(): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS)
                .where(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME.eq(BidNoticeEnrichmentStatus.NO_ROWS.name)),
        )
}
