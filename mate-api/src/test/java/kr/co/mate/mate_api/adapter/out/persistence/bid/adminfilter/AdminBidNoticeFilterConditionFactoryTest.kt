package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeFinalIndustryConditionBuilder
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeParticipationRegionCurrentConditionBuilder
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountPresence
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountType
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeDataQualityFlag
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeDateType
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeEligibilityFlag
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeQuickFilter
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeScheduleStatus
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import org.assertj.core.api.Assertions.assertThat
import org.jooq.impl.DSL
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

class AdminBidNoticeFilterConditionFactoryTest {
    private val factory =
        AdminBidNoticeFilterConditionFactory(
            BidNoticeFinalIndustryConditionBuilder(),
            BidNoticeParticipationRegionCurrentConditionBuilder(),
        )
    private val baseAmountAggregate =
        AdminBidNoticeBaseAmountAggregate(
            table = DSL.table(DSL.name("bid_notice_base_amounts")),
            bidNoticeId = DSL.field(DSL.name("bid_notice_base_amounts", "bid_notice_id"), Long::class.java),
            rawValueCount = DSL.field(DSL.name("bid_notice_base_amounts", "raw_value_count"), Int::class.java),
            canonicalValueCount = DSL.field(DSL.name("bid_notice_base_amounts", "canonical_value_count"), Int::class.java),
            minBaseAmount = DSL.field(DSL.name("bid_notice_base_amounts", "min_base_amount"), BigDecimal::class.java),
            maxBaseAmount = DSL.field(DSL.name("bid_notice_base_amounts", "max_base_amount"), BigDecimal::class.java),
            matchesRequestedRange = DSL.field(DSL.name("bid_notice_base_amounts", "matches_requested_range"), Boolean::class.java),
        )
    private val evaluatedAt = OffsetDateTime.parse("2026-08-14T09:30:00+09:00")
    private val rowBaseAmount = DSL.field(DSL.name("admin_rows", "base_amount"), BigDecimal::class.java)

    @Test
    @DisplayName("일정과 날짜 필터는 선택한 업무 시각 필드를 경계 포함 조건으로 변환한다")
    fun condition_scheduleAndDateTypes_renderExpectedTimeFields() {
        val scheduleSql =
            AdminBidNoticeScheduleStatus.entries.associateWith { status ->
                factory.condition(query(scheduleStatus = status), evaluatedAt).toString()
            }

        assertThat(scheduleSql.getValue(AdminBidNoticeScheduleStatus.UPCOMING)).contains("bid_begin_date")
        assertThat(scheduleSql.getValue(AdminBidNoticeScheduleStatus.OPEN)).contains("bid_begin_date", "bid_end_date")
        assertThat(scheduleSql.getValue(AdminBidNoticeScheduleStatus.CLOSED)).contains("bid_end_date", "open_date")
        assertThat(scheduleSql.getValue(AdminBidNoticeScheduleStatus.OPENED)).contains("open_date")

        val expectedFields =
            mapOf(
                AdminBidNoticeDateType.NOTICE_PUBLISHED to "notice_published_at",
                AdminBidNoticeDateType.BID_BEGIN to "bid_begin_date",
                AdminBidNoticeDateType.BID_CLOSE to "bid_end_date",
                AdminBidNoticeDateType.OPEN to "open_date",
            )
        expectedFields.forEach { (type, field) ->
            val sql =
                factory
                    .condition(
                        query(
                            dateType = type,
                            from = LocalDate.parse("2026-08-01"),
                            to = LocalDate.parse("2026-08-14"),
                        ),
                        evaluatedAt,
                    ).toString()
            assertThat(sql).contains(field, "2026-08-01", "2026-08-15")
        }
    }

    @Test
    @DisplayName("자격·금액·보강 상태 필터는 같은 그룹은 OR이고 다른 그룹은 함께 적용한다")
    fun condition_eligibilityAmountAndStatuses_renderCombinedContract() {
        val sql =
            factory
                .condition(
                    query(
                        eligibilityFlags = AdminBidNoticeEligibilityFlag.entries.toSet(),
                        amountType = AdminBidNoticeAmountType.BASE_PRICE,
                        amountMin = 10_000,
                        amountMax = 20_000,
                        amountPresence = AdminBidNoticeAmountPresence.HAS_VALUE,
                        lowerBoundRateMin = BigDecimal("80.0"),
                        lowerBoundRateMax = BigDecimal("90.0"),
                        baseAmountStatuses = BidNoticeBaseAmountPublicationStatus.entries.toSet(),
                        aValueStatuses = BidNoticeAValueAcquisitionStatus.entries.toSet(),
                        participationRegionStatuses = BidNoticeEnrichmentStatus.entries.toSet(),
                        regionMappingStatuses = BidNoticeParticipationRegionMappingStatus.entries.toSet(),
                    ),
                    evaluatedAt,
                    baseAmountAggregate,
                ).toString()

        assertThat(sql).contains(
            "is_local_restricted",
            "regional_mandatory_joint_contract_rule",
            "is_pq_required",
            "performance_competition",
            "is_site_explanation_required",
            "mutual_market_entry_allowed",
            "is_detailed_bid",
            "bid_notice_base_amounts",
            "bid_notice_a_values",
            "bid_notice_enrichment_statuses",
            "bid_notice_participation_region_publications",
            "bid_notice_participation_region_current_items",
            "HAS_ROWS",
            "lower_bound_rate",
        )
        assertThat(sql).doesNotContain("bid_notice_participation_regions")
    }

    @Test
    @DisplayName("업종·지역 keyword와 품질·빠른 필터는 현재 active 관계와 최신 Run을 기준으로 SQL을 만든다")
    fun condition_keywordsQualityAndQuickFilters_renderCorrelatedSubqueries() {
        val sql =
            factory
                .condition(
                    query(
                        industryKeyword = "토목%_\\",
                        participationRegionKeyword = "창원%_\\",
                        dataQualityFlags = AdminBidNoticeDataQualityFlag.entries.toSet(),
                        quickFilters = AdminBidNoticeQuickFilter.entries.toSet(),
                    ),
                    evaluatedAt,
                    baseAmountAggregate,
                ).toString()

        assertThat(sql).contains(
            "bid_notice_license_limit_publications",
            "bid_notice_license_limit_current_industries",
            "bid_notice_participation_region_publications",
            "bid_notice_participation_region_current_items",
            "HAS_ROWS",
            "nara_collection_run_notices",
            "nara_source_payload_processing_jobs",
            "bid_notice_purchase_item_section_states",
            "bid_notice_result_collection_targets",
            "deleted_at",
            "is null",
        )
        assertThat(sql).doesNotContain(
            "bid_notice_industries",
            "bid_notice_license_limit_groups",
            "bid_notice_participation_regions",
        )
    }

    @Test
    @DisplayName("금액 존재 여부와 정렬은 선택한 금액 기준을 그대로 사용한다")
    fun conditionAndSort_amountVariants_renderSelectedFieldsAndStableId() {
        AdminBidNoticeAmountType.entries.forEach { amountType ->
            val hasValue =
                factory.condition(
                    query(amountType = amountType, amountPresence = AdminBidNoticeAmountPresence.HAS_VALUE),
                    evaluatedAt,
                    baseAmountAggregate,
                )
            val missing =
                factory.condition(
                    query(amountType = amountType, amountPresence = AdminBidNoticeAmountPresence.MISSING),
                    evaluatedAt,
                    baseAmountAggregate,
                )

            assertThat(hasValue.toString()).contains("is not null")
            assertThat(missing.toString()).contains("is null")
        }

        AdminBidNoticeListSort.entries.forEach { sort ->
            val fields = factory.sortFields(query(sort = sort, amountType = AdminBidNoticeAmountType.ESTIMATED_PRICE))

            assertThat(fields).hasSize(2)
            assertThat(fields.last().toString()).contains("id", "asc")
        }
    }

    @Test
    @DisplayName("필터가 없으면 조건을 추가하지 않고 UNKNOWN과 명시 상태를 함께 조회할 수 있다")
    fun condition_emptyAndMixedUnknown_preservesOptionalContracts() {
        assertThat(factory.condition(query(), evaluatedAt).toString()).isEqualTo("true")

        val sql =
            factory
                .condition(
                    query(
                        participationRegionStatuses =
                            setOf(
                                BidNoticeEnrichmentStatus.UNKNOWN,
                                BidNoticeEnrichmentStatus.HAS_ROWS,
                            ),
                    ),
                    evaluatedAt,
                ).toString()

        assertThat(sql).contains("UNKNOWN", "HAS_ROWS", "not exists")
    }

    @Test
    @DisplayName("행 BASE_PRICE 조건은 존재하는 범위 경계와 현재 행 값만 사용한다")
    fun conditionForRow_basePrice_usesSafeRangeAndCurrentRow() {
        val minOnly =
            factory
                .conditionForRow(
                    query(amountMin = 10_000, amountPresence = AdminBidNoticeAmountPresence.HAS_VALUE),
                    evaluatedAt,
                    rowBaseAmount,
                ).toString()
        val maxOnly = factory.conditionForRow(query(amountMax = 20_000), evaluatedAt, rowBaseAmount).toString()

        assertThat(minOnly).contains("admin_rows", "base_amount", ">=", "is not null").doesNotContain("matches_requested_range")
        assertThat(minOnly).doesNotContain("<=")
        assertThat(maxOnly).contains("admin_rows", "base_amount", "<=").doesNotContain(">=")
    }

    @Test
    @DisplayName("행 금액 품질 조건은 공고 금액과 현재 행 값의 기존 논리를 유지한다")
    fun conditionForRow_baseAmountQuality_preservesContracts() {
        AdminBidNoticeAmountType.entries.forEach { amountType ->
            val missingAmount =
                factory
                    .conditionForRow(
                        query(amountType = amountType, dataQualityFlags = setOf(AdminBidNoticeDataQualityFlag.MISSING_AMOUNT)),
                        evaluatedAt,
                        rowBaseAmount,
                    ).toString()
            assertThat(missingAmount).contains("budget_amount", "estimated_price", "admin_rows", "base_amount", "is null")
        }

        val publishedMissing =
            factory
                .conditionForRow(
                    query(dataQualityFlags = setOf(AdminBidNoticeDataQualityFlag.PUBLISHED_BASE_PRICE_MISSING)),
                    evaluatedAt,
                    rowBaseAmount,
                ).toString()
        val quickMissing =
            factory
                .conditionForRow(
                    query(quickFilters = setOf(AdminBidNoticeQuickFilter.BASE_AMOUNT_MISSING)),
                    evaluatedAt,
                    rowBaseAmount,
                ).toString()

        assertThat(publishedMissing).contains("PUBLISHED", "admin_rows", "base_amount", "not", "is not null")
        assertThat(quickMissing).contains("PUBLISHED", "admin_rows", "base_amount", "not", "is not null", "not exists")
    }

    @Test
    @DisplayName("행 정렬 factory는 모든 관리자 sort에 주 정렬과 ID ASC만 반환한다")
    fun sortFieldsForRow_allSorts_returnPrimaryAndIdOnly() {
        AdminBidNoticeListSort.entries.forEach { sort ->
            val fields = factory.sortFieldsForRow(query(sort = sort), rowBaseAmount)

            assertThat(fields).hasSize(2)
            assertThat(fields.last().toString()).contains("id", "asc")
        }
        assertThat(
            factory.sortFieldsForRow(query(sort = AdminBidNoticeListSort.AMOUNT_DESC), rowBaseAmount).first().toString(),
        ).contains("admin_rows", "base_amount", "desc", "nulls last")
    }

    private fun query(
        scheduleStatus: AdminBidNoticeScheduleStatus? = null,
        dateType: AdminBidNoticeDateType = AdminBidNoticeDateType.BID_CLOSE,
        from: LocalDate? = null,
        to: LocalDate? = null,
        industryKeyword: String? = null,
        participationRegionKeyword: String? = null,
        eligibilityFlags: Set<AdminBidNoticeEligibilityFlag> = emptySet(),
        amountType: AdminBidNoticeAmountType = AdminBidNoticeAmountType.BASE_PRICE,
        amountMin: Long? = null,
        amountMax: Long? = null,
        amountPresence: AdminBidNoticeAmountPresence? = null,
        lowerBoundRateMin: BigDecimal? = null,
        lowerBoundRateMax: BigDecimal? = null,
        baseAmountStatuses: Set<BidNoticeBaseAmountPublicationStatus> = emptySet(),
        aValueStatuses: Set<BidNoticeAValueAcquisitionStatus> = emptySet(),
        participationRegionStatuses: Set<BidNoticeEnrichmentStatus> = emptySet(),
        regionMappingStatuses: Set<BidNoticeParticipationRegionMappingStatus> = emptySet(),
        dataQualityFlags: Set<AdminBidNoticeDataQualityFlag> = emptySet(),
        quickFilters: Set<AdminBidNoticeQuickFilter> = emptySet(),
        sort: AdminBidNoticeListSort = AdminBidNoticeListSort.BID_CLOSE_ASC,
    ) = AdminBidNoticeListQuery(
        publicQuery = BidNoticeListQuery(),
        scheduleStatus = scheduleStatus,
        dateType = dateType,
        from = from,
        to = to,
        industryKeyword = industryKeyword,
        participationRegionKeyword = participationRegionKeyword,
        eligibilityFlags = eligibilityFlags,
        amountType = amountType,
        amountMin = amountMin,
        amountMax = amountMax,
        amountPresence = amountPresence,
        lowerBoundRateMin = lowerBoundRateMin,
        lowerBoundRateMax = lowerBoundRateMax,
        baseAmountStatuses = baseAmountStatuses,
        aValueStatuses = aValueStatuses,
        participationRegionStatuses = participationRegionStatuses,
        regionMappingStatuses = regionMappingStatuses,
        dataQualityFlags = dataQualityFlags,
        quickFilters = quickFilters,
        sort = sort,
    )
}
