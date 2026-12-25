package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAuthorizationConfigurer
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

@WebMvcTest(BidForecastScorecardController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=operations-token",
        "mate.internal-api.token-required=true",
    ],
)
class BidForecastScorecardControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidForecastScorecardQueryUseCase

    @Test
    fun `로그인하지 않아도 AI 투찰가의 성적을 본다`() {
        `when`(useCase.getScorecard()).thenReturn(SCORECARD)

        mockMvc
            .perform(get(PATH))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.summary.from").value("2026-10-19"))
            .andExpect(jsonPath("$.data.summary.openingCount").value(19_034))
            .andExpect(jsonPath("$.data.summary.backtestOpeningCount").value(19_000))
            .andExpect(jsonPath("$.data.summary.averageMultiple").value(1.67))
            .andExpect(jsonPath("$.data.summary.companyCountErrorRatio").value(1.65))
            .andExpect(jsonPath("$.data.summary.actualFirstPlaceMultiple").value(nullValue()))
            .andExpect(jsonPath("$.data.byType[0].bidType").value("GOODS"))
            .andExpect(jsonPath("$.data.byType[0].topTenShare").value(0.655))
            .andExpect(jsonPath("$.data.byMonth[0].month").value("2026-10"))
            .andExpect(jsonPath("$.data.byMonth[0].betterThanFirstPlaceShare").value(0.31))
            .andExpect(jsonPath("$.data.byMonth[0].belowMinimumShare").value(0.22))
            .andExpect(jsonPath("$.data.byMonth[0].topTenShare").value(0.35))
            .andExpect(jsonPath("$.data.byWeek[0].weekStart").value("2026-10-19"))
            .andExpect(jsonPath("$.data.calibration[0].fromProbability").value(0.06))
            .andExpect(jsonPath("$.data.calibration[0].toProbability").value(nullValue()))
            .andExpect(jsonPath("$.data.calibration[0].predictedCount").value(11.4))
            .andExpect(jsonPath("$.data.calibration[0].expectedCount").value(10.9))
            .andExpect(jsonPath("$.data.calibration[0].actualCount").value(9))
            .andExpect(jsonPath("$.data.recent[0].forecastAmount").value(90_832_500))
            .andExpect(jsonPath("$.data.recent[0].position").value("BELOW_MINIMUM"))
            .andExpect(jsonPath("$.data.recent[0].sameAmountCompanyCount").value(2))
    }

    @Test
    fun `넣어 본 개찰이 없으면 빈 성적을 돌려준다`() {
        `when`(useCase.getScorecard()).thenReturn(
            BidForecastScorecardResult(null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList()),
        )

        mockMvc
            .perform(get(PATH))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.summary").value(nullValue()))
            .andExpect(jsonPath("$.data.byMonth").isEmpty)
            .andExpect(jsonPath("$.data.recent").isEmpty)
    }

    private companion object {
        const val PATH = "/api/v1/bid-notices/forecast-scorecard"
        private val SCORECARD =
            BidForecastScorecardResult(
                summary =
                    BidForecastScorecardResult.Summary(
                        from = LocalDate.parse("2026-10-19"),
                        to = LocalDate.parse("2026-12-04"),
                        openingCount = 19_034,
                        backtestOpeningCount = 19_000,
                        expectedFirstPlaceCount = BigDecimal("1200.5"),
                        averageFirstPlaceCount = BigDecimal("719.7"),
                        averageMultiple = BigDecimal("1.67"),
                        firstPlaceCount = 1_190,
                        actualFirstPlaceMultiple = null,
                        companyCountErrorRatio = BigDecimal("1.65"),
                        companyCountCoverage = BigDecimal("0.846"),
                    ),
                byType =
                    listOf(
                        BidForecastScorecardResult.TypeScore(
                            bidType = BidType.GOODS,
                            openingCount = 3_900,
                            averageMultiple = BigDecimal("2.22"),
                            belowMinimumShare = BigDecimal("0.101"),
                            topTenShare = BigDecimal("0.655"),
                        ),
                    ),
                byMonth =
                    listOf(
                        BidForecastScorecardResult.MonthScore(
                            month = YearMonth.of(2026, 10),
                            openingCount = 5_100,
                            averageMultiple = BigDecimal("1.58"),
                            betterThanFirstPlaceShare = BigDecimal("0.31"),
                            belowMinimumShare = BigDecimal("0.22"),
                            topTenShare = BigDecimal("0.35"),
                        ),
                    ),
                byWeek = listOf(BidForecastScorecardResult.WeekScore(LocalDate.parse("2026-10-19"), 2_800, BigDecimal("1.52"))),
                calibration =
                    listOf(
                        BidForecastScorecardResult.Calibration(
                            fromProbability = BigDecimal("0.06"),
                            toProbability = null,
                            openingCount = 100,
                            predictedCount = BigDecimal("11.4"),
                            expectedCount = BigDecimal("10.9"),
                            actualCount = 9,
                        ),
                    ),
                recent =
                    listOf(
                        BidForecastScorecardResult.ScoredOpening(
                            bidNoticeId = 7,
                            openedOn = LocalDate.parse("2026-12-04"),
                            noticeName = "합성 공사",
                            companyCount = 49,
                            forecastRate = BigDecimal("100.925"),
                            forecastAmount = BigDecimal("90832500"),
                            plannedPriceRate = BigDecimal("101.1"),
                            position = BidAmountPosition.BELOW_MINIMUM,
                            openingRank = null,
                            sameAmountCompanyCount = 2,
                            averageMultiple = BigDecimal("1.20"),
                        ),
                    ),
            )
    }
}
