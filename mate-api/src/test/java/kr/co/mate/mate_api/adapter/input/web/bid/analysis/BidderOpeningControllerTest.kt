package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningPageResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderBidResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderOpeningPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderOpeningQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderOpeningResult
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

@WebMvcTest(BidderOpeningController::class)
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
class BidderOpeningControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var useCase: BidderOpeningQueryUseCase

    @Test
    fun `로그인하지 않으면 투찰을 찾기 전에 401이다`() {
        listOf("my-company", "bidders/7").forEach { mockMvc.perform(get("$PATH/$it/openings")).andExpect(status().isUnauthorized) }

        verifyNoInteractions(useCase)
    }

    @Test
    fun `우리 회사 투찰은 저장하지 않는 응답이고 정하지 않은 조건은 기본값이다`() {
        givenAuthentication()
        val period = BidAnalysisPeriodQuery(months = 3, bidType = null)
        val query = BidderOpeningPageQuery(period, isFirstPlaceOnly = false, page = 0, size = 10)
        `when`(useCase.getMyCompanyOpenings(ACCOUNT_ID, query)).thenReturn(BidOpeningPageResult(listOf(OPENING), 0, 10, totalElements = 11))

        mockMvc
            .perform(get("$PATH/my-company/openings").header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.openings[0].noticeName").value("합성 공사"))
            .andExpect(jsonPath("$.data.openings[0].openedOn").value("2026-12-24"))
            .andExpect(jsonPath("$.data.openings[0].bidAmount").value(nullValue()))
            .andExpect(jsonPath("$.data.openings[0].belowMinimumOrder").value(2))
            .andExpect(jsonPath("$.data.openings[0].forecast.rate").value(100.125))
            .andExpect(jsonPath("$.data.openings[0].forecast.sameAmountCompanyCount").value(2))
            .andExpect(jsonPath("$.data.totalPages").value(2))
            .andExpect(jsonPath("$.data.hasNext").value(true))
    }

    @Test
    fun `업체 투찰은 고른 조건으로 찾는다`() {
        givenAuthentication()
        val period = BidAnalysisPeriodQuery(months = 6, BidType.SERVICE)
        val query = BidderOpeningPageQuery(period, isFirstPlaceOnly = true, page = 2, size = 20)
        `when`(useCase.getBidderOpenings(7, query)).thenReturn(BidOpeningPageResult(emptyList(), 2, 20, totalElements = 0))

        mockMvc
            .perform(
                get("$PATH/bidders/7/openings?months=6&bidType=SERVICE&firstPlaceOnly=true&page=2&size=20")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.openings").isEmpty)
            .andExpect(jsonPath("$.data.totalElements").value(0))
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(any() ?: AccessAuthenticationCommand("placeholder"))
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        const val TOKEN = "header.payload.signature"
        const val PATH = "/api/v1/bid-analysis"
        private val PRINCIPAL = AccountPrincipal(ACCOUNT_ID, UUID.fromString("10000000-0000-0000-0000-000000000153"))
        private val OPENING =
            BidderOpeningResult(
                bid =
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
                agencyName = "합성시",
                companyCount = 30,
                bidAmount = null,
                belowMinimumOrder = 2,
                firstPlaceProbability = BigDecimal("0.012821"),
                averageMultiple = BigDecimal("0.38"),
            )
    }
}
