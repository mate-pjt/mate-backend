package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAuthorizationConfigurer
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidCompetitionResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidRateZoneResult
import kr.co.mate.mate_api.domain.bidanalysis.BidMinimumAmount
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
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

    @Test
    fun `로그인하지 않아도 요약을 볼 수 있고 탈락선은 규칙별 금액과 함께 나온다`() {
        val available = BidOpeningSummaryResult(BidOpeningAnalysisStatus.AVAILABLE, COMPETITION)
        `when`(useCase.getSummary(BidOpeningQuery(7, 8))).thenReturn(available)

        mockMvc
            .perform(get("/api/v1/bid-notices/7/bid-results/8/analysis"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("AVAILABLE"))
            .andExpect(jsonPath("$.data.competition.minimumAmount").value(90_900_000))
            .andExpect(jsonPath("$.data.competition.minimumAmountBasis").value("LOWER_LIMIT"))
            .andExpect(jsonPath("$.data.competition.lowerLimitAmount").value(90_900_000))
            .andExpect(jsonPath("$.data.competition.constructionCostAmount").value(80_000_000))
            .andExpect(jsonPath("$.data.competition.firstPlace.companyName").value("나 업체"))
            .andExpect(jsonPath("$.data.competition.firstPlace.position").value("ELIGIBLE"))
            .andExpect(jsonPath("$.data.competition.firstPlace.combinationCount").value(364))
            .andExpect(jsonPath("$.data.competition.mostFavorable.firstPlaceProbability").value(0.266667))
            .andExpect(jsonPath("$.data.competition.rateZones[0].fromRate").value(101.0))
            .andExpect(jsonPath("$.data.competition.rateZones[0].firstPlaceCombinationCount").value(364))
    }

    @Test
    fun `계산할 수 없는 회차는 이유와 함께 200이고 없는 회차는 404다`() {
        val unknown = BidOpeningSummaryResult(BidOpeningAnalysisStatus.A_VALUE_UNKNOWN, competition = null)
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
        val FIRST_PLACE =
            BidOpeningCompanyResult(
                openingRank = 1,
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
