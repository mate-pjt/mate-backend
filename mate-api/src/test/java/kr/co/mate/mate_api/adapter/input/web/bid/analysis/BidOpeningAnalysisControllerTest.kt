package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAuthorizationConfigurer
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidCompetitionResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidDrawOutcomeQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanySort
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningDetailQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningLadderPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningLadderRowResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningPageResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPlannedPriceResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidRateZoneResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidReservePriceDrawResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidReservePriceResult
import kr.co.mate.mate_api.domain.bidanalysis.BidMinimumAmount
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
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

@WebMvcTest(BidOpeningAnalysisController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class)
class BidOpeningAnalysisControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidOpeningAnalysisQueryUseCase

    @MockitoBean
    private lateinit var detailUseCase: BidOpeningDetailQueryUseCase

    @Test
    fun `로그인하지 않아도 요약을 볼 수 있고 탈락선은 규칙별 금액과 함께 나온다`() {
        val available = BidOpeningSummaryResult(BidOpeningAnalysisStatus.AVAILABLE, COMPETITION, DRAW)
        `when`(useCase.getSummary(BidOpeningQuery(7, 8))).thenReturn(available)

        mockMvc
            .perform(get("/api/v1/bid-notices/7/bid-results/8/analysis"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("AVAILABLE"))
            .andExpect(jsonPath("$.data.competition.minimumAmount").value(90_900_000))
            .andExpect(jsonPath("$.data.competition.minimumAmountBasis").value("LOWER_LIMIT"))
            .andExpect(jsonPath("$.data.competition.lowerLimitAmount").value(90_900_000))
            .andExpect(jsonPath("$.data.competition.constructionCostAmount").value(80_000_000))
            .andExpect(jsonPath("$.data.competition.firstPlace.bidderId").value(11))
            .andExpect(jsonPath("$.data.competition.firstPlace.companyName").value("나 업체"))
            .andExpect(jsonPath("$.data.competition.firstPlace.position").value("ELIGIBLE"))
            .andExpect(jsonPath("$.data.competition.firstPlace.combinationCount").value(364))
            .andExpect(jsonPath("$.data.competition.mostFavorable.firstPlaceProbability").value(0.266667))
            .andExpect(jsonPath("$.data.competition.rateZones[0].fromRate").value(101.0))
            .andExpect(jsonPath("$.data.competition.rateZones[0].firstPlaceCombinationCount").value(364))
            .andExpect(jsonPath("$.data.draw.reservePrices[0].isDrawn").value(true))
            .andExpect(jsonPath("$.data.draw.reservePrices[0].drawCount").value(3))
            .andExpect(jsonPath("$.data.draw.lowerCombinationCount").value(1001))
    }

    @Test
    fun `업체 목록은 정렬과 쪽을 받고, 보내지 않으면 개찰 순위 순 첫 쪽이다`() {
        val page = BidOpeningPageResult(listOf(FIRST_PLACE), page = 0, size = 20, totalElements = 21)
        `when`(detailUseCase.getCompanies(BidOpeningCompanyPageQuery(OPENING, BidOpeningCompanySort.RANK, 0, 20))).thenReturn(page)
        `when`(detailUseCase.getCompanies(BidOpeningCompanyPageQuery(OPENING, BidOpeningCompanySort.PROBABILITY, 1, 20)))
            .thenReturn(page.copy(items = emptyList(), page = 1))

        mockMvc
            .perform(get("$PATH/companies"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.companies[0].companyName").value("나 업체"))
            .andExpect(jsonPath("$.data.totalElements").value(21))
            .andExpect(jsonPath("$.data.totalPages").value(2))
            .andExpect(jsonPath("$.data.hasNext").value(true))
        mockMvc
            .perform(get("$PATH/companies?sort=PROBABILITY&page=1"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.companies").isEmpty)
            .andExpect(jsonPath("$.data.hasNext").value(false))
        mockMvc.perform(get("$PATH/companies?sort=NAME")).andExpect(status().isBadRequest)
    }

    @Test
    fun `구간은 줄마다 예정가격 후보와 업체 중 하나만 채운다`() {
        val rows = listOf(BidOpeningLadderRowResult.PlannedPrice(PLANNED_PRICE), BidOpeningLadderRowResult.Company(FIRST_PLACE))
        `when`(detailUseCase.getLadder(BidOpeningLadderPageQuery(OPENING, BigDecimal("101.0"), 0, 30)))
            .thenReturn(BidOpeningPageResult(rows, page = 0, size = 30, totalElements = 2))

        mockMvc
            .perform(get("$PATH/ladder?fromRate=101.0&size=30"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.rows[0].plannedPrice.isActual").value(true))
            .andExpect(jsonPath("$.data.rows[0].plannedPrice.firstPlaceCompanyCount").value(1))
            .andExpect(jsonPath("$.data.rows[0].plannedPrice.firstPlaceCompanyName").value("나 업체"))
            .andExpect(jsonPath("$.data.rows[0].company").isEmpty)
            .andExpect(jsonPath("$.data.rows[1].plannedPrice").isEmpty)
            .andExpect(jsonPath("$.data.rows[1].company.bidAmount").value(90_900_000))
    }

    @Test
    fun `금액과 번호를 바꿔 본 결과를 돌려준다`() {
        val amount = BigDecimal("90900001")
        val outcome =
            BidAmountOutcomeResult(
                bidAmount = amount,
                bidRate = BigDecimal("101.0000"),
                position = BidAmountPosition.ELIGIBLE,
                expectedRank = 1,
                belowMinimumOrder = null,
                combinationCount = 364,
                sameAmountCompanyCount = 1,
                firstPlaceProbability = BigDecimal("0.266667"),
                averageMultiple = BigDecimal("1.07"),
            )
        `when`(detailUseCase.getAmountOutcome(BidAmountOutcomeQuery(OPENING, amount, BigDecimal("90900000")))).thenReturn(outcome)
        `when`(detailUseCase.getDrawOutcome(BidDrawOutcomeQuery(OPENING, listOf(3, 5, 7, 11)))).thenReturn(PLANNED_PRICE)

        mockMvc
            .perform(get("$PATH/amount-outcome?amount=90900001&replacedAmount=90900000"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.expectedRank").value(1))
            .andExpect(jsonPath("$.data.belowMinimumOrder").value(nullValue()))
            .andExpect(jsonPath("$.data.averageMultiple").value(1.07))
        mockMvc
            .perform(get("$PATH/draw-outcome?numbers=3,5,7,11"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.price").value(101_000_000))
            .andExpect(jsonPath("$.data.minimumAmount").value(90_900_000))
        mockMvc.perform(get("$PATH/draw-outcome?numbers=3,오")).andExpect(status().isBadRequest)
    }

    @Test
    fun `계산할 수 없는 회차는 이유와 함께 200이고 없는 회차는 404다`() {
        val unknown = BidOpeningSummaryResult(BidOpeningAnalysisStatus.A_VALUE_UNKNOWN, competition = null, draw = null)
        `when`(useCase.getSummary(BidOpeningQuery(7, 8))).thenReturn(unknown)
        `when`(useCase.getSummary(BidOpeningQuery(7, 9))).thenThrow(MateException(GlobalErrorCode.RESOURCE_NOT_FOUND))

        mockMvc
            .perform(get("/api/v1/bid-notices/7/bid-results/8/analysis"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("A_VALUE_UNKNOWN"))
            .andExpect(jsonPath("$.data.competition").isEmpty)
        mockMvc
            .perform(get("/api/v1/bid-notices/7/bid-results/9/analysis"))
            .andExpect(status().isNotFound)
    }

    private companion object {
        const val PATH = "/api/v1/bid-notices/7/bid-results/8/analysis"
        val OPENING = BidOpeningQuery(7, 8)
        val PLANNED_PRICE =
            BidPlannedPriceResult(
                price = BigDecimal("101000000"),
                rate = BigDecimal("101.0000"),
                combinationCount = 364,
                isActual = true,
                minimumAmount = BigDecimal("90900000"),
                firstPlaceAmount = BigDecimal("90900000"),
                firstPlaceCompanyCount = 1,
                firstPlaceCompanyName = "나 업체",
            )
        val DRAW =
            BidReservePriceDrawResult(
                reservePrices =
                    listOf(
                        BidReservePriceResult(1, BigDecimal("100000000"), BigDecimal("100.0000"), isDrawn = true, drawCount = 3),
                    ),
                averageRate = BigDecimal("100.2667"),
                lowerCombinationCount = 1001,
                sameCombinationCount = 364,
                lowestRate = BigDecimal("100.0000"),
                highestRate = BigDecimal("101.0000"),
            )
        val FIRST_PLACE =
            BidOpeningCompanyResult(
                openingRank = 1,
                bidderId = 11,
                companyName = "나 업체",
                ceoName = "대표",
                bidAmount = BigDecimal("90900000"),
                bidRate = BigDecimal("101.0000"),
                position = BidAmountPosition.ELIGIBLE,
                belowMinimumOrder = null,
                combinationCount = 364,
                sameAmountCompanyCount = 1,
                firstPlaceProbability = BigDecimal("0.266667"),
                averageMultiple = BigDecimal("1.07"),
                resultRemark = "정상",
            )
        val COMPETITION =
            BidCompetitionResult(
                baseAmount = BigDecimal("100000000"),
                plannedPrice = BigDecimal("101000000"),
                plannedPriceRate = BigDecimal("101.0000"),
                lowerLimitRate = BigDecimal("90"),
                aValue = BigDecimal.ZERO,
                minimumAmount = BidMinimumAmount(BigDecimal("90900000"), constructionCostAmount = BigDecimal("80000000")),
                companyCount = 4,
                belowMinimumCompanyCount = 2,
                firstPlace = FIRST_PLACE,
                mostFavorable = FIRST_PLACE,
                rateZones = listOf(BidRateZoneResult(BigDecimal("101.0"), 364, 1, 364)),
                companyCountBelowZones = 1,
                companyCountAboveZones = 1,
            )
    }
}
