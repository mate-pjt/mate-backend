package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastStatus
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
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(BidForecastController::class)
@AutoConfigureMockMvc
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    UserApiSecurityConfiguration::class,
)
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
class BidForecastControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var forecasts: BidForecastQueryUseCase

    @Test
    fun `AI 투찰가는 로그인해야 본다`() {
        mockMvc.perform(get(FORECAST_PATH)).andExpect(status().isUnauthorized)

        verifyNoInteractions(forecasts)
    }

    @Test
    fun `AI 투찰가와 근거를 저장하지 않는 응답으로 돌려준다`() {
        givenAuthentication()
        `when`(forecasts.getForecast(ACCOUNT_ID, 7)).thenReturn(BidForecastResult(BidForecastStatus.AVAILABLE, DETAIL))

        mockMvc
            .perform(get(FORECAST_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.status").value("AVAILABLE"))
            .andExpect(jsonPath("$.data.forecast.recommended.bidAmount").value(90_832_500))
            .andExpect(jsonPath("$.data.forecast.recommended.belowMinimumProbability").value(0.15))
            .andExpect(jsonPath("$.data.forecast.expectedCompanyCountHigh").value(90))
            .andExpect(jsonPath("$.data.forecast.learnedUntil").value("2026-12-24"))
            .andExpect(jsonPath("$.data.forecast.zones[0].plannedPriceShare").value(0.1))
            .andExpect(jsonPath("$.data.forecast.chances[0].firstPlaceProbability").value(0.03))
            .andExpect(jsonPath("$.data.forecast.topZones[0].rank").value(1))
            .andExpect(jsonPath("$.data.forecast.topZones[0].fromRate").value(100.9))
            .andExpect(jsonPath("$.data.forecast.topZones[0].rate").value(100.925))
    }

    @Test
    fun `예측할 수 없는 공고는 이유만 알려 준다`() {
        givenAuthentication()
        `when`(forecasts.getForecast(ACCOUNT_ID, 7)).thenReturn(BidForecastResult(BidForecastStatus.PREPARING, detail = null))

        mockMvc
            .perform(get(FORECAST_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("PREPARING"))
            .andExpect(jsonPath("$.data.forecast").value(nullValue()))
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(any() ?: AccessAuthenticationCommand("placeholder"))
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        const val TOKEN = "header.payload.signature"
        const val FORECAST_PATH = "/api/v1/bid-analysis/bid-notices/7/forecast"
        private val PRINCIPAL = AccountPrincipal(ACCOUNT_ID, UUID.fromString("10000000-0000-0000-0000-000000000153"))
        private val BID =
            BidForecastResult.Bid(
                rate = BigDecimal("100.925"),
                bidAmount = BigDecimal("90832500"),
                firstPlaceProbability = BigDecimal("0.03"),
                averageMultiple = BigDecimal("1.50"),
                belowMinimumProbability = BigDecimal("0.15"),
            )
        private val ZONE =
            BidForecastResult.Zone(BigDecimal("100.9"), plannedPriceShare = BigDecimal("0.1"), companyShare = BigDecimal("0.2"))
        private val DETAIL =
            BidForecastResult.Detail(
                recommended = BID,
                averageProbability = BigDecimal("0.02"),
                expectedCompanyCount = 50,
                expectedCompanyCountLow = 30,
                expectedCompanyCountHigh = 90,
                similarOpeningCount = 1_200,
                learnedFrom = LocalDate.parse("2026-10-19"),
                learnedUntil = LocalDate.parse("2026-12-24"),
                generatedAt = OffsetDateTime.parse("2026-12-25T00:00:00Z"),
                zones = listOf(ZONE),
                chances = listOf(BidForecastResult.Chance(BigDecimal("100.90"), BigDecimal("0.03"))),
                topZones = listOf(BidForecastResult.TopZone(ZONE, BID)),
            )
    }
}
