package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencySummaryResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceTendency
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

@WebMvcTest(AgencyAnalysisController::class)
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
class AgencyAnalysisControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var agencies: AgencyAnalysisQueryUseCase

    @Test
    fun `로그인하지 않으면 401이다`() {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized)
        mockMvc.perform(get("$PATH/31")).andExpect(status().isUnauthorized)

        verifyNoInteractions(agencies)
    }

    @Test
    fun `이름으로 발주기관을 찾는다`() {
        givenAuthentication()
        `when`(agencies.findAgencies(BidAnalysisPeriodQuery(months = 6, BidType.SERVICE), "합성"))
            .thenReturn(listOf(AgencySummaryResult(31, "합성시", 42, 57, BigDecimal("99.9312"))))

        mockMvc
            .perform(get("$PATH?months=6&bidType=SERVICE&keyword=합성").header(HttpHeaders.AUTHORIZATION, BEARER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].agencyId").value(31))
            .andExpect(jsonPath("$.data[0].agencyName").value("합성시"))
            .andExpect(jsonPath("$.data[0].openingCount").value(42))
            .andExpect(jsonPath("$.data[0].medianCompanyCount").value(57))
            .andExpect(jsonPath("$.data[0].averageRate").value(99.9312))
    }

    @Test
    fun `기간을 고르지 않으면 최근 세 달을 분석한다`() {
        givenAuthentication()
        `when`(agencies.getAgency(31, BidAnalysisPeriodQuery(months = 3, bidType = null))).thenReturn(ANALYSIS)

        mockMvc
            .perform(get("$PATH/31").header(HttpHeaders.AUTHORIZATION, BEARER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.agencyName").value("합성시"))
            .andExpect(jsonPath("$.data.from").value("2026-10-01"))
            .andExpect(jsonPath("$.data.summary.recentAverageRate").value(nullValue()))
            .andExpect(jsonPath("$.data.summary.reservePriceRange").value(3))
            .andExpect(jsonPath("$.data.summary.drawVerdict").value("TOO_FEW"))
            .andExpect(jsonPath("$.data.summary.repeatedWinnerShare").value(0.5))
            .andExpect(jsonPath("$.data.zones[0].fromRate").value(99.9))
            .andExpect(jsonPath("$.data.zones[0].expectedShare").value(0.09))
            .andExpect(jsonPath("$.data.history[0].firstPlaceRate").value(nullValue()))
            .andExpect(jsonPath("$.data.history[0].openedOn").value("2026-12-04"))
            .andExpect(jsonPath("$.data.months[0].month").value("2026-12"))
            .andExpect(jsonPath("$.data.months[0].highestRate").value(101.2))
            .andExpect(jsonPath("$.data.numbers[0].drawnCount").value(4))
            .andExpect(jsonPath("$.data.regulars[0].bidderId").value(202))
            .andExpect(jsonPath("$.data.regulars[0].businessNumber").doesNotExist())
            .andExpect(jsonPath("$.data.gaps[0].toCompanyCount").value(nullValue()))
            .andExpect(jsonPath("$.data.gaps[0].medianGap").value(0.0123))
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(any() ?: AccessAuthenticationCommand("placeholder"))
    }

    private companion object {
        const val PATH = "/api/v1/bid-analysis/agencies"
        const val BEARER = "Bearer header.payload.signature"
        private val PRINCIPAL = AccountPrincipal(42, UUID.fromString("10000000-0000-0000-0000-000000000152"))
        private val ANALYSIS =
            AgencyAnalysisResult(
                agencyId = 31,
                agencyName = "합성시",
                from = LocalDate.parse("2026-10-01"),
                to = LocalDate.parse("2026-12-04"),
                summary =
                    AgencyAnalysisResult.Summary(
                        openingCount = 1,
                        medianCompanyCount = 250,
                        averageRate = BigDecimal("99.9312"),
                        medianRate = BigDecimal("99.9312"),
                        recentAverageRate = null,
                        reservePriceRange = 3,
                        drawVerdict = PlannedPriceTendency.TOO_FEW,
                        newcomerShare = BigDecimal("0.4"),
                        repeatedWinnerShare = BigDecimal("0.5"),
                    ),
                zones = listOf(AgencyAnalysisResult.RateZone(BigDecimal("99.9"), 1, BigDecimal("0.09"), BigDecimal("0.12"))),
                history =
                    listOf(
                        AgencyAnalysisResult.Opening(7, LocalDate.parse("2026-12-04"), "합성 공사", BigDecimal("99.9312"), null, 250),
                    ),
                months =
                    listOf(
                        AgencyAnalysisResult.Month(
                            month = YearMonth.parse("2026-12"),
                            openingCount = 1,
                            averageRate = BigDecimal("99.9312"),
                            lowestRate = BigDecimal("98.7"),
                            highestRate = BigDecimal("101.2"),
                            medianCompanyCount = 250,
                        ),
                    ),
                numbers = listOf(AgencyAnalysisResult.DrawnNumber(number = 1, drawnCount = 4)),
                regulars = listOf(AgencyAnalysisResult.Regular(202, "합성건설", 9, 1, BigDecimal("1.35"))),
                gaps = listOf(AgencyAnalysisResult.FirstPlaceGap(201, null, 1, BigDecimal("0.0123"))),
            )
    }
}
