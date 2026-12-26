package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAuthorizationConfigurer
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidNoticeAnalysisQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidNoticeAnalysisResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningForecastQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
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

@WebMvcTest(BidForecastController::class, BidNoticeAnalysisController::class, BidOpeningForecastController::class)
@AutoConfigureMockMvc
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    UserApiSecurityConfiguration::class,
    BidNoticeAuthorizationConfigurer::class,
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

    @MockitoBean
    private lateinit var analyses: BidNoticeAnalysisQueryUseCase

    @MockitoBean
    private lateinit var outcomes: BidOpeningForecastQueryUseCase

    @Test
    fun `AI 투찰가와 공고별 요약은 로그인해야 본다`() {
        listOf(FORECAST_PATH, "$LIST_PATH?ids=7").forEach { mockMvc.perform(get(it)).andExpect(status().isUnauthorized) }

        verifyNoInteractions(forecasts, analyses)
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

    @Test
    fun `쉼표로 나눈 공고 ID를 받아 공고마다 AI 투찰가와 개찰 결과를 돌려준다`() {
        givenAuthentication()
        val eligible = BidNoticeAnalysisResult.Standing(BidAmountPosition.ELIGIBLE, 2, null, sameAmountCompanyCount = 4)
        val missed = BidNoticeAnalysisResult.Standing(BidAmountPosition.BELOW_MINIMUM, null, 3, sameAmountCompanyCount = 1)
        `when`(analyses.getAnalyses(ACCOUNT_ID, listOf(7, 9))).thenReturn(
            listOf(
                BidNoticeAnalysisResult(7, BidNoticeAnalysisResult.Forecast(BigDecimal("90832500"), eligible), missed),
                BidNoticeAnalysisResult(9, forecast = null, myCompanyResult = null),
            ),
        )

        mockMvc
            .perform(get("$LIST_PATH?ids=7,9").header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data[0].forecast.bidAmount").value(90_832_500))
            .andExpect(jsonPath("$.data[0].forecast.result.openingRank").value(2))
            .andExpect(jsonPath("$.data[0].forecast.result.sameAmountCompanyCount").value(4))
            .andExpect(jsonPath("$.data[0].myCompanyResult.position").value("BELOW_MINIMUM"))
            .andExpect(jsonPath("$.data[0].myCompanyResult.belowMinimumOrder").value(3))
            .andExpect(jsonPath("$.data[1].bidNoticeId").value(9))
            .andExpect(jsonPath("$.data[1].forecast").value(nullValue()))
            .andExpect(jsonPath("$.data[1].myCompanyResult").value(nullValue()))
    }

    @Test
    fun `공고 ID를 보내지 않거나 사이를 비우면 서버 오류가 아니라 입력 오류로 답한다`() {
        givenAuthentication()
        mapOf(LIST_PATH to emptyList(), "$LIST_PATH?ids=1,,2" to listOf(1L, 0L, 2L)).forEach { (path, ids) ->
            `when`(analyses.getAnalyses(ACCOUNT_ID, ids)).thenThrow(MateException(GlobalErrorCode.INVALID_INPUT_VALUE))
            mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")).andExpect(status().isBadRequest)
        }
    }

    @Test
    fun `끝난 개찰에 AI 투찰가를 넣어 본 결과는 로그인 없이 본다`() {
        `when`(outcomes.getForecastOutcome(BidOpeningQuery(7, 8))).thenReturn(OUTCOME)

        mockMvc
            .perform(get(OUTCOME_PATH))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.forecast.bidAmount").value(90_832_500))
            .andExpect(jsonPath("$.data.forecast.position").value("BELOW_MINIMUM"))
            .andExpect(jsonPath("$.data.forecast.belowMinimumOrder").value(3))
            .andExpect(jsonPath("$.data.forecast.expectedRank").value(nullValue()))
        `when`(outcomes.getForecastOutcome(BidOpeningQuery(7, 8))).thenReturn(null)
        mockMvc.perform(get(OUTCOME_PATH)).andExpect(status().isOk).andExpect(jsonPath("$.data.forecast").value(nullValue()))
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(any() ?: AccessAuthenticationCommand("placeholder"))
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        const val TOKEN = "header.payload.signature"
        const val LIST_PATH = "/api/v1/bid-analysis/bid-notices"
        const val FORECAST_PATH = "$LIST_PATH/7/forecast"
        const val OUTCOME_PATH = "/api/v1/bid-notices/7/bid-results/8/analysis/forecast"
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
        private val OUTCOME =
            BidAmountOutcomeResult(
                bidAmount = BigDecimal("90832500"),
                bidRate = BigDecimal("100.9250"),
                position = BidAmountPosition.BELOW_MINIMUM,
                expectedRank = null,
                belowMinimumOrder = 3,
                combinationCount = 17,
                sameAmountCompanyCount = 1,
                firstPlaceProbability = BigDecimal("0.012454"),
                averageMultiple = BigDecimal("0.05"),
            )
    }
}
