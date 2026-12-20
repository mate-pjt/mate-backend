package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeListQueryParameterValidator
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionReasonCode
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.BidNoticeQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeClassificationScope
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeJointSupplyAgreementReceiptType
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListRowKind
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListRowResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeMetadataAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeRegionalMandatoryStatus
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeResultSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BooleanMetadata
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verify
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
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime

@WebMvcTest(BidNoticeQueryController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class, BidNoticeListQueryParameterValidator::class)
class BidNoticeQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeQueryUseCase

    @Test
    @DisplayName("공고 목록을 CommonResponse로 반환하고 query parameter를 use case query로 변환한다")
    fun getBidNotices_validRequest_returnsListResponse() {
        var capturedQuery: BidNoticeListQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            listResult()
        }.`when`(useCase).getBidNotices(anyListQuery())

        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("keyword", " 환경개선 ")
                    .param("bidCloseFrom", "2026-07-01")
                    .param("bidCloseTo", "2026-07-31")
                    .param("page", "1")
                    .param("size", "10")
                    .param("sort", "bidCloseAt,asc"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.items[0].id").value(101))
            .andExpect(jsonPath("$.data.items[0].bidNtceNo").value("R25BK01252718"))
            .andExpect(jsonPath("$.data.items[0].noticeName").value("대전보건대학교 혁신지원사업 학과 환경개선공사"))
            .andExpect(jsonPath("$.data.items[0].bidType").value("CONSTRUCTION"))
            .andExpect(jsonPath("$.data.items[0].status").value("NORMAL"))
            .andExpect(jsonPath("$.data.items[0].noticeChangedAt").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].changeReason").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].bidBeginAt").value("2026-06-25T10:00:00+09:00"))
            .andExpect(jsonPath("$.data.items[0].bidCloseAt").value("2026-07-01T10:00:00+09:00"))
            .andExpect(jsonPath("$.data.items[0].budgetAmount").value(83_100_000))
            .andExpect(jsonPath("$.data.items[0].lowerBoundRate").value(87.745))
            .andExpect(jsonPath("$.data.items[0].lowerBoundRateStatus").value("PROVIDED"))
            .andExpect(jsonPath("$.data.items[0].baseAmountPublicationStatus").value("UNCHECKED"))
            .andExpect(jsonPath("$.data.items[0].baseAmountCollectionState").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].aValueAcquisitionStatus").value("WAITING_BASE_AMOUNT"))
            .andExpect(jsonPath("$.data.page").value(1))
            .andExpect(jsonPath("$.data.size").value(10))
            .andExpect(jsonPath("$.data.totalElements").value(21))
            .andExpect(jsonPath("$.data.totalPages").value(3))
            .andExpect(jsonPath("$.data.hasNext").value(true))

        val query = requireNotNull(capturedQuery)
        assertThat(query.keyword).isEqualTo("환경개선")
        assertThat(query.bidCloseFrom).isEqualTo(LocalDate.of(2026, 7, 1))
        assertThat(query.bidCloseTo).isEqualTo(LocalDate.of(2026, 7, 31))
        assertThat(query.page).isEqualTo(1)
        assertThat(query.size).isEqualTo(10)
        assertThat(query.sort).isEqualTo(BidNoticeListSort.BID_CLOSE_ASC)
    }

    @Test
    @DisplayName("공개 목록의 복수 필터와 범위를 use case query로 변환한다")
    fun getBidNotices_extendedFilters_passesCompleteQuery() {
        var capturedQuery: BidNoticeListQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            BidNoticeListResult(items = emptyList(), page = 0, size = 20, totalElements = 0)
        }.`when`(useCase).getBidNotices(anyListQuery())

        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("bidTypes", "CONSTRUCTION", "GOODS")
                    .param("statuses", "NORMAL", "MODIFIED")
                    .param("progressStates", "OPEN", "RESULT_AVAILABLE")
                    .param("regionCodes", "11", "30")
                    .param("industryCodes", "0001", "4999")
                    .param("contractMethods", "GENERAL", "LIMITED", "NEGOTIATED")
                    .param("noticePublishedFrom", "2026-07-01")
                    .param("noticePublishedTo", "2026-07-31")
                    .param("estimatedPriceMin", "1000000")
                    .param("estimatedPriceMax", "90000000")
                    .param("sort", "estimatedPrice,desc"),
            ).andExpect(status().isOk)

        val query = requireNotNull(capturedQuery)
        assertThat(query.bidTypes).containsExactlyInAnyOrder(BidType.CONSTRUCTION, BidType.GOODS)
        assertThat(query.statuses).containsExactlyInAnyOrder(BidNoticeStatus.NORMAL, BidNoticeStatus.MODIFIED)
        assertThat(query.progressStates).containsExactlyInAnyOrder(BidNoticeProgressState.OPEN, BidNoticeProgressState.RESULT_AVAILABLE)
        assertThat(query.regionCodes).containsExactlyInAnyOrder("11", "30")
        assertThat(query.industryCodes).containsExactlyInAnyOrder("0001", "4999")
        assertThat(query.contractMethods)
            .containsExactlyInAnyOrder(ContractMethod.GENERAL, ContractMethod.LIMITED, ContractMethod.NEGOTIATED)
        assertThat(query.noticePublishedFrom).isEqualTo(LocalDate.of(2026, 7, 1))
        assertThat(query.noticePublishedTo).isEqualTo(LocalDate.of(2026, 7, 31))
        assertThat(query.estimatedPriceMin).isEqualTo(1_000_000L)
        assertThat(query.estimatedPriceMax).isEqualTo(90_000_000L)
        assertThat(query.sort).isEqualTo(BidNoticeListSort.ESTIMATED_PRICE_DESC)
    }

    @Test
    @DisplayName("분류 행 목록 조건과 현재 행 정보를 HTTP 계약으로 전달하고 소수 기초금액은 숫자 그대로 응답한다")
    fun getBidNotices_activeView_passesTypedFiltersAndReturnsRow() {
        var capturedQuery: BidNoticeListQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            BidNoticeListResult(
                items =
                    listOf(
                        summaryResult(
                            row =
                                BidNoticeListRowResult(
                                    kind = BidNoticeListRowKind.CLASSIFICATION,
                                    bidClsfcNo = "2",
                                    knownClassificationCount = 3,
                                    baseAmount = BigDecimal("1578.86"),
                                ),
                        ),
                    ),
                page = 0,
                size = 20,
                totalElements = 1,
            )
        }.`when`(useCase).getBidNotices(anyListQuery())

        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("view", "ALL")
                    .param("regionCodes", "30")
                    .param("regionOnly", "true")
                    .param("dateType", "BID_CLOSE")
                    .param("dateFrom", "2026-08-01")
                    .param("dateTo", "2026-08-31")
                    .param("amountType", "BASE_PRICE")
                    .param("amountMin", "10000")
                    .param("amountMax", "20000")
                    .param("jointContract", "AVAILABLE"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].row.kind").value("CLASSIFICATION"))
            .andExpect(jsonPath("$.data.items[0].row.bidClsfcNo").value("2"))
            .andExpect(jsonPath("$.data.items[0].row.knownClassificationCount").value(3))
            .andExpect(jsonPath("$.data.items[0].row.baseAmount").value(1578.86))

        val query = requireNotNull(capturedQuery)
        assertThat(query.view).isEqualTo(BidNoticeListView.ALL)
        assertThat(query.sort).isEqualTo(BidNoticeListSort.NOTICE_PUBLISHED_DESC)
        assertThat(query.dateType).isEqualTo(PersonalBidNoticeDateType.BID_CLOSE)
        assertThat(query.amountType).isEqualTo(PersonalBidNoticeAmountType.BASE_PRICE)
        assertThat(query.regionOnly).isTrue()
        assertThat(query.jointContract).isEqualTo(PersonalBidNoticeJointContract.AVAILABLE)
    }

    @Test
    @DisplayName("결과 목록은 개찰일 정렬과 분류별 원본 결과·제한 수집 상태를 반환한다")
    fun getBidNotices_resultView_returnsResultAndCollectionStates() {
        var capturedQuery: BidNoticeListQuery? = null
        val succeeded =
            BidNoticeSectionCollectionState(
                status = BidNoticeSectionCollectionStatus.SUCCEEDED,
                reasonCode = BidNoticeSectionCollectionReasonCode.COLLECTION_COMPLETED,
                freshness = BidNoticeSectionFreshness.CURRENT,
                lastAttemptedAt = null,
                lastSuccessfulAt = null,
                sourceVersionAt = null,
            )
        val baseAmountProcessing =
            BidNoticeSectionCollectionState(
                status = BidNoticeSectionCollectionStatus.PROCESSING,
                reasonCode = BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING,
                freshness = BidNoticeSectionFreshness.STALE,
                lastAttemptedAt = OffsetDateTime.parse("2026-08-26T10:00:00+09:00"),
                lastSuccessfulAt = OffsetDateTime.parse("2026-08-25T10:00:00+09:00"),
                sourceVersionAt = OffsetDateTime.parse("2026-08-26T09:00:00+09:00"),
            )
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            BidNoticeListResult(
                items =
                    listOf(
                        summaryResult(
                            row = BidNoticeListRowResult(BidNoticeListRowKind.CLASSIFICATION, "2", 2, 10_000L.toBigDecimal()),
                            resultSummary =
                                BidNoticeResultSummaryResult(
                                    bidResultId = 91L,
                                    rebidNo = "001",
                                    status = kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus.AWARDED,
                                    plannedOpenAt = LocalDateTime.of(2026, 8, 10, 11, 0),
                                    actualOpenAt = LocalDateTime.of(2026, 8, 10, 11, 5),
                                    winnerName = "메이트",
                                    successfulBidAmount = BigDecimal("1234.56"),
                                    successfulBidRate = BigDecimal("87.654321"),
                                    participantCount = 7,
                                    openingFirstPlace =
                                        kr.co.mate.mate_api.application.port.input.bid.notice.result
                                            .BidNoticeOpeningFirstPlaceResult(
                                                "개찰업체",
                                                BigDecimal("86.25"),
                                            ),
                                ),
                            participationRegionStatus = BidNoticeEnrichmentStatus.NO_ROWS,
                            participationRegionCount = 0,
                            participationRegionCollectionState = succeeded,
                            baseAmountCollectionState = baseAmountProcessing,
                            licenseLimitStatus = BidNoticeEnrichmentStatus.HAS_ROWS,
                            licenseLimitCollectionState = succeeded,
                        ),
                    ),
                page = 0,
                size = 20,
                totalElements = 1,
            )
        }.`when`(useCase).getBidNotices(anyListQuery())

        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("view", "RESULT")
                    .param("dateFrom", "2026-08-01")
                    .param("dateTo", "2026-08-31"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].resultSummary.rebidNo").value("001"))
            .andExpect(jsonPath("$.data.items[0].resultSummary.winnerName").value("메이트"))
            .andExpect(jsonPath("$.data.items[0].resultSummary.successfulBidAmount").value(1234.56))
            .andExpect(jsonPath("$.data.items[0].resultSummary.successfulBidRate").value(87.654321))
            .andExpect(jsonPath("$.data.items[0].resultSummary.openingFirstPlace.companyName").value("개찰업체"))
            .andExpect(jsonPath("$.data.items[0].resultSummary.openingFirstPlace.bidRate").value(86.25))
            .andExpect(jsonPath("$.data.items[0].participationRegionStatus").value("NO_ROWS"))
            .andExpect(jsonPath("$.data.items[0].participationRegionCollectionState.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.data.items[0].baseAmountCollectionState.status").value("PROCESSING"))
            .andExpect(jsonPath("$.data.items[0].baseAmountCollectionState.reasonCode").value("SOURCE_PROCESSING"))
            .andExpect(jsonPath("$.data.items[0].baseAmountCollectionState.freshness").value("STALE"))
            .andExpect(jsonPath("$.data.items[0].licenseLimitStatus").value("HAS_ROWS"))

        assertThat(requireNotNull(capturedQuery).view).isEqualTo(BidNoticeListView.RESULT)
        assertThat(requireNotNull(capturedQuery).sort).isEqualTo(BidNoticeListSort.RESULT_OPEN_DESC)
        assertThat(requireNotNull(capturedQuery).dateType).isNull()
    }

    @Test
    @DisplayName("일반 목록은 게시일순과 기존 마감일순을 허용하고 곧 마감은 게시일순을 거절한다")
    fun getBidNotices_allowsLatestSortOnlyForAllActiveRows() {
        val sorts = mutableListOf<BidNoticeListSort>()
        doAnswer { invocation ->
            sorts.add(invocation.getArgument<BidNoticeListQuery>(0).sort)
            BidNoticeListResult(items = emptyList(), page = 0, size = 20, totalElements = 0)
        }.`when`(useCase).getBidNotices(anyListQuery())

        for (sort in listOf("noticePublishedAt,desc", "bidCloseAt,asc")) {
            mockMvc
                .perform(get("/api/v1/bid-notices").param("view", "ALL").param("sort", sort))
                .andExpect(status().isOk)
        }
        mockMvc
            .perform(get("/api/v1/bid-notices").param("view", "CLOSING_SOON").param("sort", "noticePublishedAt,desc"))
            .andExpect(status().isBadRequest)
        assertThat(sorts).containsExactly(BidNoticeListSort.NOTICE_PUBLISHED_DESC, BidNoticeListSort.BID_CLOSE_ASC)
    }

    @Test
    @DisplayName("결과 목록에 날짜 종류나 마감일 정렬을 보내면 거절한다")
    fun getBidNotices_resultViewWithContradictoryDateOrSort_returnsBadRequest() {
        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("view", "RESULT")
                    .param("dateType", "BID_CLOSE")
                    .param("dateFrom", "2026-08-01"),
            ).andExpect(status().isBadRequest)
        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("view", "RESULT")
                    .param("sort", "bidCloseAt,asc"),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("view가 정한 상태와 기존 상태 조건을 함께 보내면 거절한다")
    fun getBidNotices_activeViewWithLegacyState_returnsBadRequest() {
        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("view", "ALL")
                    .param("progressStates", "OPEN"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("지원하지 않는 query parameter는 C001로 거부한다")
    fun getBidNotices_unknownParameter_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("silentTypo", "value"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("blank keyword는 검색어 없이 목록 조회한다")
    fun getBidNotices_blankKeyword_passesNullKeyword() {
        var capturedQuery: BidNoticeListQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            BidNoticeListResult(items = emptyList(), page = 0, size = 20, totalElements = 0)
        }.`when`(useCase).getBidNotices(anyListQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices").param("keyword", "   "))
            .andExpect(status().isOk)

        assertThat(requireNotNull(capturedQuery).keyword).isNull()
    }

    @Test
    @DisplayName("query parameter를 생략하면 목록 조회 기본값을 사용한다")
    fun getBidNotices_noParams_usesDefaults() {
        var capturedQuery: BidNoticeListQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            BidNoticeListResult(items = emptyList(), page = 0, size = 20, totalElements = 0)
        }.`when`(useCase).getBidNotices(anyListQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items").isEmpty)
            .andExpect(jsonPath("$.data.totalPages").value(0))
            .andExpect(jsonPath("$.data.hasNext").value(false))

        val query = requireNotNull(capturedQuery)
        assertThat(query.keyword).isNull()
        assertThat(query.bidCloseFrom).isNull()
        assertThat(query.bidCloseTo).isNull()
        assertThat(query.page).isZero()
        assertThat(query.size).isEqualTo(20)
        assertThat(query.sort).isEqualTo(BidNoticeListSort.BID_CLOSE_ASC)
    }

    @Test
    @DisplayName("size가 0이면 400 Bad Request를 반환한다")
    fun getBidNotices_zeroSize_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("size", "0"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("size가 최대값이면 목록 조회에 사용한다")
    fun getBidNotices_maxSize_passesMaxSize() {
        var capturedQuery: BidNoticeListQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            BidNoticeListResult(items = emptyList(), page = 0, size = 100, totalElements = 0)
        }.`when`(useCase).getBidNotices(anyListQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices").param("size", "100"))
            .andExpect(status().isOk)

        assertThat(requireNotNull(capturedQuery).size).isEqualTo(100)
    }

    @Test
    @DisplayName("nullable 목록 필드는 JSON null로 반환한다")
    fun getBidNotices_nullableSummaryFields_returnsJsonNulls() {
        doAnswer {
            BidNoticeListResult(
                items =
                    listOf(
                        summaryResult(
                            bidBeginAt = null,
                            bidCloseAt = null,
                            openAt = null,
                            budgetAmount = null,
                            estimatedPrice = null,
                            basePrice = null,
                            lowerBoundRate = null,
                        ),
                    ),
                page = 0,
                size = 20,
                totalElements = 1,
            )
        }.`when`(useCase).getBidNotices(anyListQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].bidBeginAt").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].bidCloseAt").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].openAt").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].budgetAmount").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].estimatedPrice").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].basePrice").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].lowerBoundRate").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].lowerBoundRateStatus").value("NOT_PROVIDED"))
    }

    @Test
    @DisplayName("목록 조회 API는 인증 없이 호출할 수 있다")
    fun getBidNotices_withoutAuthentication_isPermitted() {
        doAnswer { listResult() }.`when`(useCase).getBidNotices(anyListQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices"))
            .andExpect(status().isOk)

        verify(useCase).getBidNotices(anyListQuery())
    }

    @Test
    @DisplayName("공고 상세를 CommonResponse로 반환하고 path variable을 use case query로 변환한다")
    fun getBidNotice_existingId_returnsDetailResponse() {
        var capturedQuery: BidNoticeDetailQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            detailResult()
        }.`when`(useCase).getBidNotice(anyDetailQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices/101"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.id").value(101))
            .andExpect(jsonPath("$.data.sourceKey.bidNtceNo").value("R25BK01252718"))
            .andExpect(jsonPath("$.data.sourceKey.bidNtceOrd").value("00"))
            .andExpect(jsonPath("$.data.header.noticeName").value("대전보건대학교 혁신지원사업 학과 환경개선공사"))
            .andExpect(jsonPath("$.data.header.bidType").value("CONSTRUCTION"))
            .andExpect(jsonPath("$.data.header.status").value("MODIFIED"))
            .andExpect(jsonPath("$.data.header.noticeChangedAt").value("2026-08-11T14:30:00+09:00"))
            .andExpect(jsonPath("$.data.header.changeReason").value("공동수급협정서 접수 여부 변경"))
            .andExpect(jsonPath("$.data.amount.budgetAmount").value(83_100_000))
            .andExpect(jsonPath("$.data.amount.estimatedPrice").value(80_900_909))
            .andExpect(jsonPath("$.data.amount.lowerBoundRate").value(87.745))
            .andExpect(jsonPath("$.data.amount.lowerBoundRateStatus").value("PROVIDED"))
            .andExpect(jsonPath("$.data.amount.pureConstructionCost").value(10_355_375))
            .andExpect(jsonPath("$.data.amount.baseAmountPublicationStatus").value("UNCHECKED"))
            .andExpect(jsonPath("$.data.amount.aValueAcquisitionStatus").value("WAITING_BASE_AMOUNT"))
            .andExpect(jsonPath("$.data.amount.hasAValue").doesNotExist())
            .andExpect(jsonPath("$.data.agencies.noticeAgency.name").value("대전보건대학교"))
            .andExpect(jsonPath("$.data.eligibility.isLocalRestricted").value(true))
            .andExpect(jsonPath("$.data.eligibility.isSiteExplanationRequired").value(false))
            .andExpect(jsonPath("$.data.eligibility.siteExplanationRequired").doesNotExist())
            .andExpect(jsonPath("$.data.eligibility.siteExplanationRequirement.value").value(nullValue()))
            .andExpect(jsonPath("$.data.eligibility.siteExplanationRequirement.availability").value("UNKNOWN"))
            .andExpect(jsonPath("$.data.schedule.siteExplanationAt").value(nullValue()))
            .andExpect(jsonPath("$.data.schedule.siteExplanationAvailability").value("UNKNOWN"))
            .andExpect(jsonPath("$.data.dataInfo.noticeSourceVersionAt").value("2026-08-11T14:30:00+09:00"))
            .andExpect(jsonPath("$.data.dataInfo.noticeLastFetchedAt").value("2026-08-12T10:00:00+09:00"))
            .andExpect(jsonPath("$.data.procedure.contractMethod").value("LIMITED"))
            .andExpect(jsonPath("$.data.eligibility.industries").isEmpty)
            .andExpect(jsonPath("$.data.eligibility.participationRegions").isEmpty)
            .andExpect(jsonPath("$.data.schedule.bidCloseAt").value("2026-07-01T10:00:00+09:00"))
            .andExpect(jsonPath("$.data.attachments").doesNotExist())
            .andExpect(jsonPath("$.data.originalNotice.available").value(false))
            .andExpect(jsonPath("$.data.originalNotice.noticeUrl").value("https://example.com/notice"))

        assertThat(requireNotNull(capturedQuery).id).isEqualTo(101L)
        assertThat(requireNotNull(capturedQuery).bidClsfcNo).isNull()
    }

    @Test
    fun getBidNotice_siteExplanationShowsSourceValuesWithoutClaimingAttendance() {
        val base = detailResult()
        doAnswer {
            base.copy(
                eligibility =
                    base.eligibility.copy(
                        isSiteExplanationRequired = true,
                        siteExplanationRequirement = BooleanMetadata(true, BidNoticeMetadataAvailability.PROVIDED),
                    ),
                schedule =
                    base.schedule.copy(
                        siteExplanationAt = OffsetDateTime.parse("2026-08-13T00:30:00Z"),
                        siteExplanationAvailability = BidNoticeMetadataAvailability.PROVIDED,
                    ),
            )
        }.`when`(useCase).getBidNotice(anyDetailQuery())
        mockMvc
            .perform(get("/api/v1/bid-notices/101"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.eligibility.isSiteExplanationRequired").value(true))
            .andExpect(jsonPath("$.data.eligibility.siteExplanationRequirement.value").value(true))
            .andExpect(jsonPath("$.data.eligibility.siteExplanationRequirement.availability").value("PROVIDED"))
            .andExpect(jsonPath("$.data.schedule.siteExplanationAt").value("2026-08-13T09:30:00+09:00"))
            .andExpect(jsonPath("$.data.schedule.siteExplanationAvailability").value("PROVIDED"))
    }

    @Test
    @DisplayName("상세 조회 분류 query와 전체 분류 context를 그대로 전달한다")
    fun getBidNotice_selectedClassification_returnsWholeClassificationContext() {
        var capturedQuery: BidNoticeDetailQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            detailResult().copy(
                classificationContext =
                    BidNoticeDetailResult.ClassificationContext(
                        scope = BidNoticeClassificationScope.CLASSIFICATION,
                        selectedBidClsfcNo = "10",
                        classifications =
                            listOf("1", "2", "10").map { BidNoticeDetailResult.Classification(it) },
                    ),
            )
        }.`when`(useCase).getBidNotice(anyDetailQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices/101").param("bidClsfcNo", "10"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.classificationContext.scope").value("CLASSIFICATION"))
            .andExpect(jsonPath("$.data.classificationContext.selectedBidClsfcNo").value("10"))
            .andExpect(jsonPath("$.data.classificationContext.knownClassificationCount").value(3))
            .andExpect(jsonPath("$.data.classificationContext.classifications[0].bidClsfcNo").value("1"))
            .andExpect(jsonPath("$.data.classificationContext.classifications[1].bidClsfcNo").value("2"))
            .andExpect(jsonPath("$.data.classificationContext.classifications[2].bidClsfcNo").value("10"))

        assertThat(requireNotNull(capturedQuery).bidClsfcNo).isEqualTo("10")
    }

    @Test
    @DisplayName("상세 조회 id가 숫자가 아니면 400 Bad Request를 반환한다")
    fun getBidNotice_nonNumericId_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices/not-number"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("nullable 상세 필드는 JSON null과 빈 배열로 반환한다")
    fun getBidNotice_nullableDetailFields_returnsJsonNullsAndEmptyArrays() {
        doAnswer { nullableDetailResult() }.`when`(useCase).getBidNotice(anyDetailQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices/101"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.dataInfo.noticeSourceVersionAt").value(nullValue()))
            .andExpect(jsonPath("$.data.dataInfo.noticeLastFetchedAt").value(nullValue()))
            .andExpect(jsonPath("$.data.header.noticeChangedAt").value(nullValue()))
            .andExpect(jsonPath("$.data.header.changeReason").value(nullValue()))
            .andExpect(jsonPath("$.data.header.noticeUrl").value(nullValue()))
            .andExpect(jsonPath("$.data.amount.budgetAmount").value(nullValue()))
            .andExpect(jsonPath("$.data.amount.estimatedPrice").value(nullValue()))
            .andExpect(jsonPath("$.data.amount.basePrice").value(nullValue()))
            .andExpect(jsonPath("$.data.amount.lowerBoundRate").value(nullValue()))
            .andExpect(jsonPath("$.data.amount.lowerBoundRateStatus").value("NOT_PROVIDED"))
            .andExpect(jsonPath("$.data.amount.pureConstructionCost").value(nullValue()))
            .andExpect(jsonPath("$.data.amount.baseAmountPublicationStatus").value("UNCHECKED"))
            .andExpect(jsonPath("$.data.amount.aValueAcquisitionStatus").value("WAITING_BASE_AMOUNT"))
            .andExpect(jsonPath("$.data.amount.hasAValue").doesNotExist())
            .andExpect(jsonPath("$.data.agencies.noticeAgency.name").value(nullValue()))
            .andExpect(jsonPath("$.data.agencies.demandAgency.name").value(nullValue()))
            .andExpect(jsonPath("$.data.agencies.orderingRegionName").value(nullValue()))
            .andExpect(jsonPath("$.data.procedure.bidMethod").value(nullValue()))
            .andExpect(jsonPath("$.data.procedure.contractMethod").value(nullValue()))
            .andExpect(jsonPath("$.data.procedure.successfulBidMethod").value(nullValue()))
            .andExpect(jsonPath("$.data.jointSupply.methodName").value(nullValue()))
            .andExpect(jsonPath("$.data.eligibility.industries").isEmpty)
            .andExpect(jsonPath("$.data.eligibility.participationRegions").isEmpty)
            .andExpect(jsonPath("$.data.schedule.bidBeginAt").value(nullValue()))
            .andExpect(jsonPath("$.data.schedule.bidCloseAt").value(nullValue()))
            .andExpect(jsonPath("$.data.schedule.openAt").value(nullValue()))
            .andExpect(jsonPath("$.data.attachments").doesNotExist())
            .andExpect(jsonPath("$.data.originalNotice.available").value(false))
            .andExpect(jsonPath("$.data.originalNotice.noticeUrl").value(nullValue()))
    }

    @Test
    @DisplayName("상세 조회 API는 인증 없이 호출할 수 있다")
    fun getBidNotice_withoutAuthentication_isPermitted() {
        doAnswer { detailResult() }.`when`(useCase).getBidNotice(anyDetailQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices/101"))
            .andExpect(status().isOk)

        verify(useCase).getBidNotice(anyDetailQuery())
    }

    @Test
    @DisplayName("상세 조회 대상이 없으면 404 공통 예외 응답을 반환한다")
    fun getBidNotice_missingId_returnsNotFound() {
        doAnswer {
            throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=404")
        }.`when`(useCase).getBidNotice(anyDetailQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices/404"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C003"))
            .andExpect(jsonPath("$.message").value("리소스를 찾을 수 없습니다."))
    }

    @Test
    @DisplayName("page가 음수이면 400 Bad Request를 반환한다")
    fun getBidNotices_negativePage_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("page", "-1"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("page가 숫자가 아니면 400 Bad Request를 반환한다")
    fun getBidNotices_nonNumericPage_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("page", "abc"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("투찰 마감일 형식이 올바르지 않으면 400 Bad Request를 반환한다")
    fun getBidNotices_invalidBidCloseDateFormat_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("bidCloseFrom", "not-a-date"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("size가 최대값을 넘으면 400 Bad Request를 반환한다")
    fun getBidNotices_tooLargeSize_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("size", "101"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("page와 size 조합이 offset 범위를 넘으면 400 Bad Request를 반환한다")
    fun getBidNotices_offsetOverflow_returnsBadRequest() {
        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("page", Int.MAX_VALUE.toString())
                    .param("size", "100"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("투찰 마감 시작일이 종료일보다 늦으면 400 Bad Request를 반환한다")
    fun getBidNotices_invalidDateRange_returnsBadRequest() {
        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("bidCloseFrom", "2026-08-01")
                    .param("bidCloseTo", "2026-07-31"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("지원하지 않는 sort는 400 Bad Request를 반환한다")
    fun getBidNotices_unsupportedSort_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("sort", "createdAt,desc"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    private fun anyListQuery(): BidNoticeListQuery = any(BidNoticeListQuery::class.java) ?: BidNoticeListQuery()

    private fun anyDetailQuery(): BidNoticeDetailQuery = any(BidNoticeDetailQuery::class.java) ?: BidNoticeDetailQuery(id = 0L)

    private fun listResult(): BidNoticeListResult =
        BidNoticeListResult(
            items = listOf(summaryResult()),
            page = 1,
            size = 10,
            totalElements = 21,
        )

    private fun summaryResult(
        bidBeginAt: LocalDateTime? = LocalDateTime.of(2026, 6, 25, 10, 0),
        bidCloseAt: LocalDateTime? = LocalDateTime.of(2026, 7, 1, 10, 0),
        openAt: LocalDateTime? = LocalDateTime.of(2026, 7, 1, 11, 0),
        budgetAmount: Money? = Money.wons(83_100_000L),
        estimatedPrice: Money? = Money.wons(80_900_909L),
        basePrice: BigDecimal? = null,
        lowerBoundRate: BigDecimal? = BigDecimal("87.745"),
        row: BidNoticeListRowResult? = null,
        resultSummary: BidNoticeResultSummaryResult? = null,
        participationRegionStatus: BidNoticeEnrichmentStatus = BidNoticeEnrichmentStatus.UNKNOWN,
        participationRegionCount: Int = 0,
        participationRegionCollectionState: BidNoticeSectionCollectionState? = null,
        baseAmountCollectionState: BidNoticeSectionCollectionState? = null,
        licenseLimitStatus: BidNoticeEnrichmentStatus? = null,
        licenseLimitCollectionState: BidNoticeSectionCollectionState? = null,
    ): BidNoticeSummaryResult =
        BidNoticeSummaryResult(
            id = 101L,
            bidNtceNo = "R25BK01252718",
            bidNtceOrd = "00",
            noticeName = "대전보건대학교 혁신지원사업 학과 환경개선공사",
            bidType = BidType.CONSTRUCTION,
            status = BidNoticeStatus.NORMAL,
            noticeAgencyName = "대전보건대학교",
            demandAgencyName = "대전보건대학교",
            bidBeginAt = bidBeginAt,
            bidCloseAt = bidCloseAt,
            openAt = openAt,
            budgetAmount = budgetAmount,
            estimatedPrice = estimatedPrice,
            basePrice = basePrice,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.UNCHECKED,
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT,
            lowerBoundRate = lowerBoundRate,
            participationRegionStatus = participationRegionStatus,
            participationRegionCount = participationRegionCount,
            participationRegionCollectionState = participationRegionCollectionState,
            baseAmountCollectionState = baseAmountCollectionState,
            licenseLimitStatus = licenseLimitStatus,
            licenseLimitCollectionState = licenseLimitCollectionState,
            resultSummary = resultSummary,
            row = row,
        )

    private fun detailResult(): BidNoticeDetailResult =
        BidNoticeDetailResult(
            id = 101L,
            classificationContext =
                BidNoticeDetailResult.ClassificationContext(
                    scope = BidNoticeClassificationScope.NOTICE,
                    selectedBidClsfcNo = null,
                    classifications = emptyList(),
                ),
            sourceKey =
                BidNoticeDetailResult.SourceKey(
                    bidNtceNo = "R25BK01252718",
                    bidNtceOrd = "00",
                ),
            header =
                BidNoticeDetailResult.Header(
                    noticeName = "대전보건대학교 혁신지원사업 학과 환경개선공사",
                    bidType = BidType.CONSTRUCTION,
                    status = BidNoticeStatus.MODIFIED,
                    noticeChangedAt = LocalDateTime.of(2026, 8, 11, 14, 30),
                    changeReason = "공동수급협정서 접수 여부 변경",
                    noticeUrl = "https://example.com/notice",
                    referenceNumber = null,
                ),
            amount =
                BidNoticeDetailResult.Amount(
                    budgetAmount = Money.wons(83_100_000L),
                    estimatedPrice = Money.wons(80_900_909L),
                    vatAmount = null,
                    projectAmount = null,
                    projectAmountAvailability = BidNoticeValueAvailability.INCOMPLETE_INPUT,
                    priceDecisionMethod = null,
                    basePrice = null,
                    baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.UNCHECKED,
                    baseAmountCollectionState = notRequestedState(),
                    aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT,
                    aValueCollectionState = notRequestedState(),
                    lowerBoundRate = BigDecimal("87.745"),
                    pureConstructionCost = Money.wons(10_355_375L),
                    pureConstructionCostAvailability = BidNoticeValueAvailability.PROVIDED,
                ),
            procedure =
                BidNoticeDetailResult.Procedure(
                    bidMethod = "전자입찰",
                    contractMethod = ContractMethod.LIMITED,
                    successfulBidMethod = "적격심사",
                    successfulBidMethodStandard = null,
                    internationalBid = BooleanMetadata(false, BidNoticeMetadataAvailability.PROVIDED),
                    rebidAllowed = BooleanMetadata(false, BidNoticeMetadataAvailability.PROVIDED),
                    bidSecurityCreditorName = null,
                ),
            agencies =
                BidNoticeDetailResult.Agencies(
                    noticeAgency =
                        BidNoticeDetailResult.NoticeAgency(
                            name = "대전보건대학교",
                            officerName = null,
                            officerPhone = null,
                            officerEmail = null,
                        ),
                    demandAgency =
                        BidNoticeDetailResult.DemandAgency(
                            name = "대전보건대학교",
                            officerEmail = null,
                        ),
                    orderingRegionName = null,
                ),
            eligibility =
                BidNoticeDetailResult.Eligibility(
                    isLocalRestricted = true,
                    isIndustryRestricted = false,
                    isSiteExplanationRequired = false,
                    isPqRequired = false,
                    performanceCompetition = BooleanMetadata(false, BidNoticeMetadataAvailability.PROVIDED),
                    manufacturingRestriction = BooleanMetadata(null, BidNoticeMetadataAvailability.NOT_APPLICABLE),
                    mutualMarketEntry = BooleanMetadata(false, BidNoticeMetadataAvailability.PROVIDED),
                    isDetailedBid = false,
                    licenseLimitCollectionState = notRequestedState(),
                    participationRegionCollectionState = notRequestedState(),
                ),
            jointSupply =
                BidNoticeDetailResult.JointSupply(
                    methodCode = null,
                    methodName = null,
                    agreementReceiptMethod = null,
                    agreementReceiptType = BidNoticeJointSupplyAgreementReceiptType.NOT_PROVIDED,
                    agreementDeadlineAt = null,
                    agreementDeadlineAvailability = BidNoticeMetadataAvailability.NOT_PROVIDED,
                    regionalMandatoryStatus = BidNoticeRegionalMandatoryStatus.NOT_PROVIDED,
                ),
            schedule =
                BidNoticeDetailResult.Schedule(
                    bidBeginAt = LocalDateTime.of(2026, 6, 25, 10, 0),
                    bidCloseAt = LocalDateTime.of(2026, 7, 1, 10, 0),
                    openAt = LocalDateTime.of(2026, 7, 1, 11, 0),
                ),
            originalNotice =
                BidNoticeDetailResult.OriginalNotice(
                    available = false,
                    noticeUrl = "https://example.com/notice",
                ),
            dataInfo =
                BidNoticeDetailResult.DataInfo(
                    OffsetDateTime.parse("2026-08-11T05:30:00Z"),
                    OffsetDateTime.parse("2026-08-12T01:00:00Z"),
                ),
        )

    private fun nullableDetailResult(): BidNoticeDetailResult {
        val result = detailResult()

        return result.copy(
            dataInfo = BidNoticeDetailResult.DataInfo(null, null),
            header =
                result.header.copy(
                    noticeChangedAt = null,
                    changeReason = null,
                    noticeUrl = null,
                ),
            amount =
                result.amount.copy(
                    budgetAmount = null,
                    estimatedPrice = null,
                    basePrice = null,
                    lowerBoundRate = null,
                    pureConstructionCost = null,
                ),
            agencies =
                result.agencies.copy(
                    noticeAgency = result.agencies.noticeAgency.copy(name = null),
                    demandAgency = result.agencies.demandAgency.copy(name = null),
                    orderingRegionName = null,
                ),
            procedure =
                result.procedure.copy(
                    bidMethod = null,
                    contractMethod = null,
                    successfulBidMethod = null,
                ),
            eligibility =
                result.eligibility.copy(
                    industries = emptyList(),
                    participationRegions = emptyList(),
                ),
            schedule =
                result.schedule.copy(
                    bidBeginAt = null,
                    bidCloseAt = null,
                    openAt = null,
                ),
            originalNotice = result.originalNotice.copy(available = false, noticeUrl = null),
        )
    }

    private fun notRequestedState() =
        BidNoticeSectionCollectionState(
            status = BidNoticeSectionCollectionStatus.NOT_REQUESTED,
            reasonCode = BidNoticeSectionCollectionReasonCode.NO_COLLECTION_REQUEST,
            freshness = BidNoticeSectionFreshness.NO_SUCCESS,
            lastAttemptedAt = null,
            lastSuccessfulAt = null,
            sourceVersionAt = null,
        )
}
