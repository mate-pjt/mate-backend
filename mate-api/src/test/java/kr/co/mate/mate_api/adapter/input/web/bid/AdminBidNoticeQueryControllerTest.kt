package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.AdminBidNoticeListQueryParameterValidator
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.detail.AdminBidNoticeDetailQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountPresence
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountType
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeCompactDisplayStateResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeDataQualityFlag
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeDateType
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeEligibilityFlag
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeExclusionStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListItemResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListMetadataResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListRowKind
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListRowResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeQuickFilter
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeScheduleStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeAction
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeDataQualityStatus
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionReasonCode
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeSummaryResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

@WebMvcTest(AdminBidNoticeQueryController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class, AdminBidNoticeListQueryParameterValidator::class)
class AdminBidNoticeQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var listUseCase: AdminBidNoticeListQueryUseCase

    @MockitoBean
    private lateinit var detailUseCase: AdminBidNoticeDetailQueryUseCase

    @MockitoBean
    private lateinit var managementUseCase: AdminBidNoticeManagementQueryUseCase

    @Test
    @DisplayName("관리자 목록의 모든 필터를 손실 없이 use case query로 변환한다")
    fun getBidNotices_allFilterGroups_mapsCompleteQuery() {
        var captured: AdminBidNoticeListQuery? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            AdminBidNoticeListResult(emptyList(), page = 2, size = 50, totalElements = 0)
        }.`when`(listUseCase).getBidNotices(anyAdminListQuery())

        mockMvc
            .perform(
                get("/api/v1/admin/bid-notices")
                    .param("keyword", " 창원 공사 ")
                    .param("bidType", "CONSTRUCTION")
                    .param("status", "NORMAL", "MODIFIED")
                    .param("scheduleStatus", "OPEN")
                    .param("dateType", "NOTICE_PUBLISHED")
                    .param("from", "2026-08-01")
                    .param("to", "2026-08-13")
                    .param("industryKeyword", " 토목 ")
                    .param("participationRegionKeyword", " 창원시 ")
                    .param("eligibilityFlag", "LOCAL_RESTRICTED", "PQ_REQUIRED")
                    .param("contractMethod", "GENERAL", "LIMITED")
                    .param("amountType", "ESTIMATED_PRICE")
                    .param("minAmount", "1000")
                    .param("maxAmount", "9000")
                    .param("amountPresence", "HAS_VALUE")
                    .param("lowerBoundRateMin", "87.745")
                    .param("lowerBoundRateMax", "90.000")
                    .param("baseAmountStatus", "PUBLISHED")
                    .param("aValueStatus", "RECONCILIATION_REQUIRED")
                    .param("participationRegionStatus", "FETCH_FAILED")
                    .param("regionMappingStatus", "NEEDS_REVIEW")
                    .param("dataQuality", "MISSING_SCHEDULE")
                    .param("quickFilter", "ACTION_REQUIRED")
                    .param("sort", "UPDATED_DESC")
                    .param("page", "2")
                    .param("size", "50"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.items").isEmpty)

        val query = requireNotNull(captured)
        assertThat(query.publicQuery.keyword).isEqualTo("창원 공사")
        assertThat(query.publicQuery.bidTypes).containsExactly(BidType.CONSTRUCTION)
        assertThat(query.publicQuery.statuses).containsExactlyInAnyOrder(BidNoticeStatus.NORMAL, BidNoticeStatus.MODIFIED)
        assertThat(query.publicQuery.contractMethods).containsExactlyInAnyOrder(ContractMethod.GENERAL, ContractMethod.LIMITED)
        assertThat(query.scheduleStatus).isEqualTo(AdminBidNoticeScheduleStatus.OPEN)
        assertThat(query.dateType).isEqualTo(AdminBidNoticeDateType.NOTICE_PUBLISHED)
        assertThat(query.from).isEqualTo(LocalDate.of(2026, 8, 1))
        assertThat(query.to).isEqualTo(LocalDate.of(2026, 8, 13))
        assertThat(query.industryKeyword).isEqualTo("토목")
        assertThat(query.participationRegionKeyword).isEqualTo("창원시")
        assertThat(query.eligibilityFlags)
            .containsExactlyInAnyOrder(AdminBidNoticeEligibilityFlag.LOCAL_RESTRICTED, AdminBidNoticeEligibilityFlag.PQ_REQUIRED)
        assertThat(query.amountType).isEqualTo(AdminBidNoticeAmountType.ESTIMATED_PRICE)
        assertThat(query.amountMin).isEqualTo(1_000L)
        assertThat(query.amountMax).isEqualTo(9_000L)
        assertThat(query.amountPresence).isEqualTo(AdminBidNoticeAmountPresence.HAS_VALUE)
        assertThat(query.lowerBoundRateMin).isEqualByComparingTo(BigDecimal("87.745"))
        assertThat(query.lowerBoundRateMax).isEqualByComparingTo(BigDecimal("90.000"))
        assertThat(query.baseAmountStatuses).containsExactly(BidNoticeBaseAmountPublicationStatus.PUBLISHED)
        assertThat(query.aValueStatuses).containsExactly(BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED)
        assertThat(query.participationRegionStatuses).containsExactly(BidNoticeEnrichmentStatus.FETCH_FAILED)
        assertThat(query.regionMappingStatuses).containsExactly(BidNoticeParticipationRegionMappingStatus.NEEDS_REVIEW)
        assertThat(query.dataQualityFlags).containsExactly(AdminBidNoticeDataQualityFlag.MISSING_SCHEDULE)
        assertThat(query.quickFilters).containsExactly(AdminBidNoticeQuickFilter.ACTION_REQUIRED)
        assertThat(query.sort).isEqualTo(AdminBidNoticeListSort.UPDATED_DESC)
        assertThat(query.publicQuery.page).isEqualTo(2)
        assertThat(query.publicQuery.size).isEqualTo(50)
    }

    @Test
    @DisplayName("관리자 목록은 canonical 0 1 2+ 행과 nullable key를 펼쳐진 page로 응답한다")
    fun getBidNotices_responseMatchesFrozenRowContract() {
        doAnswer { adminListResult() }.`when`(listUseCase).getBidNotices(anyAdminListQuery())

        val response =
            mockMvc
                .perform(get("/api/v1/admin/bid-notices"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.items[0].notice.id").value(20))
                .andExpect(jsonPath("$.data.items[0].notice.noticeName").value("업무용 노트북 구매"))
                .andExpect(jsonPath("$.data.items[0].row.kind").value("NOTICE"))
                .andExpect(jsonPath("$.data.items[0].row.knownClassificationCount").value(0))
                .andExpect(jsonPath("$.data.items[0].row.baseAmountAvailability").value("NOT_APPLICABLE"))
                .andExpect(jsonPath("$.data.items[1].row.bidClsfcNo").value("7"))
                .andExpect(jsonPath("$.data.items[1].row.kind").value("CLASSIFICATION"))
                .andExpect(jsonPath("$.data.items[1].row.knownClassificationCount").value(1))
                .andExpect(jsonPath("$.data.items[1].row.observedAt").value("2026-08-13T09:00:00+09:00"))
                .andExpect(jsonPath("$.data.items[1].row.baseAmount").value(8_700_000))
                .andExpect(jsonPath("$.data.items[1].row.baseAmountAvailability").value("PROVIDED"))
                .andExpect(jsonPath("$.data.items[2].row.bidClsfcNo").value("1"))
                .andExpect(jsonPath("$.data.items[3].row.bidClsfcNo").value("2"))
                .andExpect(jsonPath("$.data.items[4].row.bidClsfcNo").value("10"))
                .andExpect(jsonPath("$.data.items[4].row.knownClassificationCount").value(3))
                .andExpect(jsonPath("$.data.items[4].notice.noticeName").value("업무용 노트북 구매"))
                .andExpect(jsonPath("$.data.items[4].management.knownClassificationCount").value(3))
                .andExpect(jsonPath("$.data.items[0].management.licenseLimitStatus").value("NO_ROWS"))
                .andExpect(jsonPath("$.data.items[0].management.dataQualityStatus").value("HEALTHY"))
                .andExpect(jsonPath("$.data.items[0].management.qualityIssueCount").value(0))
                .andExpect(jsonPath("$.data.items[0].management.userPublished").value(true))
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.totalElements").value(5))
                .andExpect(jsonPath("$.data.totalPages").value(1))
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.items[0].id").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].admin").doesNotExist())
                .andReturn()
        val noticeRow =
            JsonMapper
                .builder()
                .build()
                .readTree(response.response.contentAsString)
                .path("data")
                .path("items")[0]
                .path("row")

        assertThat(noticeRow.has("bidClsfcNo")).isTrue()
        assertThat(noticeRow.path("bidClsfcNo").isNull).isTrue()
        assertThat(noticeRow.has("observedAt")).isTrue()
        assertThat(noticeRow.path("observedAt").isNull).isTrue()
        assertThat(noticeRow.has("baseAmount")).isTrue()
        assertThat(noticeRow.path("baseAmount").isNull).isTrue()
    }

    @Test
    @DisplayName("관리자 목록 pagination metadata는 펼쳐진 행 total로 hasNext를 계산한다")
    fun getBidNotices_expandedRowTotal_calculatesPaginationMetadata() {
        doAnswer {
            AdminBidNoticeListResult(
                items =
                    listOf(
                        frozenItem(
                            20L,
                            AdminBidNoticeListRowResult(
                                AdminBidNoticeListRowKind.NOTICE,
                                null,
                                0,
                                null,
                                null,
                                BidNoticeValueAvailability.NOT_APPLICABLE,
                            ),
                        ),
                    ),
                page = 0,
                size = 20,
                totalElements = 21,
            )
        }.`when`(listUseCase).getBidNotices(anyAdminListQuery())

        mockMvc
            .perform(get("/api/v1/admin/bid-notices"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.totalElements").value(21))
            .andExpect(jsonPath("$.data.totalPages").value(2))
            .andExpect(jsonPath("$.data.hasNext").value(true))
    }

    @Test
    @DisplayName("관리 요약은 공고별 품질과 운영 액션을 공통 응답으로 반환한다")
    fun getManagementSummary_returnsManagementContract() {
        doAnswer {
            AdminBidNoticeManagementResult(
                bidNoticeId = 17L,
                licenseLimitStatus = BidNoticeEnrichmentStatus.FETCH_FAILED,
                dataQualityStatus = AdminBidNoticeDataQualityStatus.INCOMPLETE,
                qualityIssueCount = 1,
                qualityIssueCodes = emptyList(),
                latestCollectionRunId = 21L,
                lastCollectedAt = OffsetDateTime.parse("2026-08-13T09:01:00+09:00"),
                lastEnrichedAt = OffsetDateTime.parse("2026-08-13T09:02:00+09:00"),
                updatedAt = OffsetDateTime.parse("2026-08-13T09:03:00+09:00"),
                revision = "17:3",
                exclusionStatus = AdminBidNoticeExclusionStatus.INCLUDED,
                availableActions = listOf(AdminBidNoticeAction.RECOLLECT_PURCHASE_ITEMS),
                userPublished = false,
            )
        }.`when`(managementUseCase).getManagementSummary(anyManagementQuery())

        mockMvc
            .perform(get("/api/v1/admin/bid-notices/17/management-summary"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.bidNoticeId").value(17))
            .andExpect(jsonPath("$.data.licenseLimitStatus").value("FETCH_FAILED"))
            .andExpect(jsonPath("$.data.dataQualityStatus").value("INCOMPLETE"))
            .andExpect(jsonPath("$.data.latestCollectionRunId").value(21))
            .andExpect(jsonPath("$.data.revision").value("17:3"))
            .andExpect(jsonPath("$.data.userPublished").value(false))
            .andExpect(jsonPath("$.data.availableActions[0]").value("RECOLLECT_PURCHASE_ITEMS"))
    }

    @Test
    @DisplayName("관리자 상세는 선택 분류를 관리자 전용 조회 계약에 전달한다")
    fun getBidNotice_selectedClassification_usesAdminDetailQuery() {
        var captured: BidNoticeDetailQuery? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND)
        }.`when`(detailUseCase).getAdminBidNotice(anyDetailQuery())

        mockMvc
            .perform(get("/api/v1/admin/bid-notices/17").param("bidClsfcNo", "2"))
            .andExpect(status().isNotFound)

        assertThat(captured).isEqualTo(BidNoticeDetailQuery(id = 17L, bidClsfcNo = "2"))
    }

    @Test
    @DisplayName("관리자 목록은 지원하지 않는 query 이름을 C001로 거부한다")
    fun getBidNotices_unknownQueryParameter_rejectsBeforeUseCase() {
        mockMvc
            .perform(get("/api/v1/admin/bid-notices").param("payloadJson", "expose"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(listUseCase)
    }

    @Test
    @DisplayName("관리자 목록은 역전된 날짜와 금액 범위를 C001로 거부한다")
    fun getBidNotices_reversedRanges_rejectsBeforeUseCase() {
        mockMvc
            .perform(
                get("/api/v1/admin/bid-notices")
                    .param("from", "2026-08-13")
                    .param("to", "2026-08-01")
                    .param("minAmount", "9000")
                    .param("maxAmount", "1000"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(listUseCase)
    }

    @Test
    @DisplayName("관리자 목록은 size 상한을 C001로 거부한다")
    fun getBidNotices_sizeOverMaximum_rejectsBeforeUseCase() {
        mockMvc
            .perform(get("/api/v1/admin/bid-notices").param("size", "101"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(listUseCase)
    }

    @Test
    @DisplayName("관리자 목록은 100을 초과하는 하한율을 C001로 거부한다")
    fun getBidNotices_lowerBoundRateOverMaximum_rejectsBeforeUseCase() {
        mockMvc
            .perform(get("/api/v1/admin/bid-notices").param("lowerBoundRateMin", "100.001"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(listUseCase)
    }

    private fun anyAdminListQuery(): AdminBidNoticeListQuery =
        any(AdminBidNoticeListQuery::class.java)
            ?: AdminBidNoticeListQuery(publicQuery = BidNoticeListQuery())

    private fun anyDetailQuery(): BidNoticeDetailQuery =
        any(BidNoticeDetailQuery::class.java)
            ?: BidNoticeDetailQuery(id = 1L)

    private fun anyManagementQuery(): AdminBidNoticeManagementQuery =
        any(AdminBidNoticeManagementQuery::class.java)
            ?: AdminBidNoticeManagementQuery(1L)

    private fun adminListResult(): AdminBidNoticeListResult =
        AdminBidNoticeListResult(
            items =
                listOf(
                    frozenItem(
                        20L,
                        AdminBidNoticeListRowResult(
                            AdminBidNoticeListRowKind.NOTICE,
                            null,
                            0,
                            null,
                            null,
                            BidNoticeValueAvailability.NOT_APPLICABLE,
                        ),
                    ),
                    frozenItem(
                        21L,
                        AdminBidNoticeListRowResult(
                            AdminBidNoticeListRowKind.CLASSIFICATION,
                            "7",
                            1,
                            FROZEN_OBSERVED_AT,
                            8_700_000L.toBigDecimal(),
                            BidNoticeValueAvailability.PROVIDED,
                        ),
                    ),
                    frozenClassificationItem(22L, "1", 8_800_000L),
                    frozenClassificationItem(22L, "2", 8_900_000L),
                    frozenClassificationItem(22L, "10", 9_000_000L),
                ),
            page = 0,
            size = 20,
            totalElements = 5,
        )

    private fun frozenClassificationItem(
        id: Long,
        bidClsfcNo: String,
        baseAmount: Long,
    ): AdminBidNoticeListItemResult =
        frozenItem(
            id,
            AdminBidNoticeListRowResult(
                AdminBidNoticeListRowKind.CLASSIFICATION,
                bidClsfcNo,
                3,
                FROZEN_OBSERVED_AT,
                baseAmount.toBigDecimal(),
                BidNoticeValueAvailability.PROVIDED,
            ),
        )

    private fun frozenItem(
        id: Long,
        row: AdminBidNoticeListRowResult,
    ) = AdminBidNoticeListItemResult(
        notice =
            BidNoticeSummaryResult(
                id = id,
                bidNtceNo = "R26BK$id",
                bidNtceOrd = "00",
                noticeName = "업무용 노트북 구매",
                bidType = BidType.GOODS,
                status = BidNoticeStatus.NORMAL,
                noticeAgencyName = "서울시",
                demandAgencyName = "서울시",
                bidBeginAt = null,
                bidCloseAt = null,
                openAt = null,
                budgetAmount = Money.wons(10_000_000L),
                estimatedPrice = Money.wons(9_000_000L),
                basePrice = null,
                baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.UNCHECKED,
                aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT,
                lowerBoundRate = null,
            ),
        row = row,
        admin =
            AdminBidNoticeListMetadataResult(
                scope = BidNoticeBaseAmountScope.CLASSIFICATION,
                knownClassificationCount = row.knownClassificationCount,
                providedValueCount = if (row.knownClassificationCount == 0) 0 else row.knownClassificationCount,
                minBaseAmount = if (row.knownClassificationCount == 3) 8_800_000L.toBigDecimal() else row.baseAmount,
                maxBaseAmount = if (row.knownClassificationCount == 3) 9_000_000L.toBigDecimal() else row.baseAmount,
                singleBaseAmount = row.baseAmount.takeIf { row.knownClassificationCount == 1 },
                lastCompleteSnapshotAt = FROZEN_OBSERVED_AT,
                classificationCatalogAvailability =
                    if (row.knownClassificationCount == 0) {
                        BidNoticeValueAvailability.SOURCE_NOT_PROVIDED
                    } else {
                        BidNoticeValueAvailability.PROVIDED
                    },
                licenseLimitStatus = BidNoticeEnrichmentStatus.NO_ROWS,
                displayState = compactDisplayState(),
                dataQualityStatus = AdminBidNoticeDataQualityStatus.HEALTHY,
                qualityIssueCount = 0,
                qualityIssueCodes = emptyList(),
                latestCollectionRunId = 21L,
                lastCollectedAt = OffsetDateTime.parse("2026-08-13T09:01:00+09:00"),
                lastEnrichedAt = null,
                updatedAt = OffsetDateTime.parse("2026-08-13T09:01:00+09:00"),
                revision = "$id:1",
                exclusionStatus = AdminBidNoticeExclusionStatus.INCLUDED,
                availableActions = listOf(AdminBidNoticeAction.RECOLLECT_PURCHASE_ITEMS),
                userPublished = true,
            ),
    )

    private fun compactDisplayState(): AdminBidNoticeCompactDisplayStateResult {
        val state =
            BidNoticeSectionCollectionState(
                status = BidNoticeSectionCollectionStatus.NOT_REQUESTED,
                reasonCode = BidNoticeSectionCollectionReasonCode.NO_COLLECTION_REQUEST,
                freshness = BidNoticeSectionFreshness.NO_SUCCESS,
                lastAttemptedAt = null,
                lastSuccessfulAt = null,
                sourceVersionAt = null,
            )
        return AdminBidNoticeCompactDisplayStateResult(
            licenseLimit = state,
            participationRegion = state,
            baseAmount = state,
            aValue = state,
            purchaseItem = state,
            purchaseItemStatus = BidNoticeEnrichmentStatus.UNKNOWN,
            bidResult = state,
            projectAmountAvailability = BidNoticeValueAvailability.INCOMPLETE_INPUT,
            pureConstructionCostAvailability = BidNoticeValueAvailability.NOT_APPLICABLE,
            bidResultCompleteness = BidNoticeResultSectionCompleteness.NOT_EVALUATED,
        )
    }

    private companion object {
        val FROZEN_OBSERVED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-13T09:00:00+09:00")
    }
}
