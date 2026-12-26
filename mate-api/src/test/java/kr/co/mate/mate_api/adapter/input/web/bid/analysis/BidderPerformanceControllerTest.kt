package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderBidResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

@WebMvcTest(BidderPerformanceController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, AuthenticationCorsConfiguration::class, UserApiSecurityConfiguration::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=operations-token",
        "mate.internal-api.token-required=true",
        "mate.auth.http.frontend-origin=https://app.mate.example",
        "mate.auth.http.allowed-frontend-origins[0]=https://app.mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
        "mate.auth.http.refresh-origin-required=true",
    ],
)
class BidderPerformanceControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var useCase: BidderPerformanceQueryUseCase

    @Test
    fun `로그인하지 않으면 성적을 모으기 전에 401이다`() {
        listOf("my-company", "bidders/7").forEach { mockMvc.perform(get("$PATH/$it/performance")).andExpect(status().isUnauthorized) }

        verifyNoInteractions(useCase)
    }

    @Test
    fun `우리 회사 성적은 저장하지 않는 응답이고 기간을 정하지 않으면 최근 석 달이다`() {
        givenAuthentication()
        `when`(useCase.getMyCompanyPerformance(ACCOUNT_ID, BidAnalysisPeriodQuery(months = 3, bidType = null))).thenReturn(PERFORMANCE)

        mockMvc
            .perform(get("$PATH/my-company/performance").header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.bidder.companyName").value("우리"))
            .andExpect(jsonPath("$.data.from").value("2026-10-19"))
            .andExpect(jsonPath("$.data.summary.averageMultiple").value(1.33))
            .andExpect(jsonPath("$.data.summary.forecast.averageMultiple").value(1.7))
            .andExpect(jsonPath("$.data.summary.forecast.expectedFirstPlaceCount").value(0.51))
            .andExpect(jsonPath("$.data.summary.forecast.bidderExpectedFirstPlaceCount").value(0.33))
            .andExpect(jsonPath("$.data.history[0].forecast.rate").value(100.125))
            .andExpect(jsonPath("$.data.history[0].forecast.sameAmountCompanyCount").value(2))
            .andExpect(jsonPath("$.data.rateZones[0].plannedPriceShare").value(0.13))
            .andExpect(jsonPath("$.data.rateBands[0].fromRate").value(nullValue()))
            .andExpect(jsonPath("$.data.rateBands[0].toRate").value(99))
            .andExpect(jsonPath("$.data.history[0].position").value("BELOW_MINIMUM"))
            .andExpect(jsonPath("$.data.agencies[0].agencyId").value(3))
            .andExpect(jsonPath("$.data.rivals[0].aheadCount").value(2))
    }

    @Test
    fun `업체 성적은 고른 기간과 업무로 모은다`() {
        givenAuthentication()
        `when`(useCase.getBidderPerformance(7, BidAnalysisPeriodQuery(months = 12, BidType.GOODS)))
            .thenReturn(PERFORMANCE.copy(summary = null))

        mockMvc
            .perform(get("$PATH/bidders/7/performance?months=12&bidType=GOODS").header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.summary").value(nullValue()))
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(any() ?: AccessAuthenticationCommand("placeholder"))
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        const val TOKEN = "header.payload.signature"
        const val PATH = "/api/v1/bid-analysis"
        private val PRINCIPAL = AccountPrincipal(ACCOUNT_ID, UUID.fromString("10000000-0000-0000-0000-000000000152"))
        private val PERFORMANCE =
            BidderPerformanceResult(
                bidder = BidderPerformanceResult.Bidder("우리", mainRegion = null),
                from = LocalDate.parse("2026-10-19"),
                to = LocalDate.parse("2026-12-24"),
                summary =
                    BidderPerformanceResult.Summary(
                        openingCount = 5,
                        excludedOpeningCount = 1,
                        firstPlaceCount = 1,
                        expectedFirstPlaceCount = BigDecimal("0.2667"),
                        averageFirstPlaceCount = BigDecimal("0.2000"),
                        averageMultiple = BigDecimal("1.33"),
                        belowMinimumCount = 2,
                        medianCompanyCount = 30,
                        forecast =
                            BidderPerformanceResult.Forecast(
                                openingCount = 4,
                                expectedFirstPlaceCount = BigDecimal("0.5100"),
                                averageMultiple = BigDecimal("1.70"),
                                bidderExpectedFirstPlaceCount = BigDecimal("0.3300"),
                            ),
                    ),
                rateZones = listOf(BidderPerformanceResult.RateZone(BigDecimal("99.9"), BigDecimal("0.13"), BigDecimal("0.20"))),
                rateBands =
                    listOf(
                        BidderPerformanceResult.RateBand(
                            fromRate = null,
                            toRate = BigDecimal(99),
                            bidCount = 0,
                            companyShare = BigDecimal("0.1"),
                            averageMultiple = null,
                            belowMinimumCount = 0,
                        ),
                    ),
                history =
                    listOf(
                        BidderBidResult(
                            bidNoticeId = 9,
                            openedOn = LocalDate.parse("2026-12-24"),
                            noticeName = "합성 공사",
                            plannedPriceRate = BigDecimal("100.2818"),
                            bidRate = BigDecimal("99.8735"),
                            position = BidAmountPosition.BELOW_MINIMUM,
                            openingRank = null,
                            forecast = BidderBidResult.Forecast(BigDecimal("100.1250"), BidAmountPosition.ELIGIBLE, 3, 2),
                        ),
                    ),
                agencies = listOf(BidderPerformanceResult.Agency(3, "합성시", bidCount = 5, firstPlaceCount = 1, BigDecimal("1.33"))),
                rivals = listOf(BidderPerformanceResult.Rival(8, "맞수", metCount = 3, aheadCount = 2)),
            )
    }
}
