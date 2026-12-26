package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListItemResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListSort
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningPageResult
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
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(BidForecastListController::class)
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
class BidForecastListControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var forecasts: BidForecastListQueryUseCase

    @Test
    fun `로그인하지 않으면 401이다`() {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized)

        verifyNoInteractions(forecasts)
    }

    @Test
    fun `아무것도 고르지 않으면 모든 공고를 마감이 빠른 순서로 스무 개씩 보여 준다`() {
        givenAuthentication()
        val query = BidForecastListQuery(null, null, isMatchedOnly = false, BidForecastListSort.CLOSING_SOON, page = 0, size = 20)
        val items = listOf(ITEM, ITEM.copy(bidNoticeId = 8, forecast = null))
        `when`(forecasts.getForecasts(42, query)).thenReturn(BidOpeningPageResult(items, 0, 20, totalElements = 21))

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, BEARER))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.page").value(0))
            .andExpect(jsonPath("$.data.size").value(20))
            .andExpect(jsonPath("$.data.totalElements").value(21))
            .andExpect(jsonPath("$.data.totalPages").value(2))
            .andExpect(jsonPath("$.data.hasNext").value(true))
            .andExpect(jsonPath("$.data.notices[0].bidNoticeId").value(7))
            .andExpect(jsonPath("$.data.notices[0].noticeName").value("합성 공고"))
            .andExpect(jsonPath("$.data.notices[0].bidType").value("CONSTRUCTION"))
            .andExpect(jsonPath("$.data.notices[0].agencyName").value(nullValue()))
            .andExpect(jsonPath("$.data.notices[0].closesAt").value("2026-11-03T01:00:00Z"))
            .andExpect(jsonPath("$.data.notices[0].forecast.baseAmount").value(100_000_000))
            .andExpect(jsonPath("$.data.notices[0].forecast.recommended.rate").value(100.9312))
            .andExpect(jsonPath("$.data.notices[0].forecast.recommended.bidAmount").value(90_838_080))
            .andExpect(jsonPath("$.data.notices[0].forecast.recommended.firstPlaceProbability").value(0.05))
            .andExpect(jsonPath("$.data.notices[0].forecast.recommended.averageMultiple").value(2.5))
            .andExpect(jsonPath("$.data.notices[0].forecast.recommended.belowMinimumProbability").value(0.09))
            .andExpect(jsonPath("$.data.notices[0].forecast.expectedCompanyCount").value(49))
            .andExpect(jsonPath("$.data.notices[0].forecast.expectedCompanyCountLow").value(20))
            .andExpect(jsonPath("$.data.notices[0].forecast.expectedCompanyCountHigh").value(120))
            .andExpect(jsonPath("$.data.notices[1].bidNoticeId").value(8))
            .andExpect(jsonPath("$.data.notices[1].forecast").value(nullValue()))
    }

    @Test
    fun `고른 조건과 순서와 쪽을 그대로 넘기고 모르는 값은 거절한다`() {
        givenAuthentication()
        val sort = BidForecastListSort.AVERAGE_MULTIPLE
        val query = BidForecastListQuery(BidType.SERVICE, "도로", isMatchedOnly = true, sort, page = 2, size = 10)
        `when`(forecasts.getForecasts(42, query)).thenReturn(BidOpeningPageResult(emptyList(), 2, 10, totalElements = 0))

        val path = "$PATH?bidType=SERVICE&keyword=도로&matchedOnly=true&sort=AVERAGE_MULTIPLE&page=2&size=10"
        mockMvc
            .perform(get(path).header(HttpHeaders.AUTHORIZATION, BEARER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notices").isEmpty)
        listOf("bidType=ALL", "sort=CHEAPEST", "matchedOnly=maybe", "page=first").forEach {
            mockMvc.perform(get("$PATH?$it").header(HttpHeaders.AUTHORIZATION, BEARER)).andExpect(status().isBadRequest)
        }
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(any() ?: AccessAuthenticationCommand("placeholder"))
    }

    private companion object {
        const val PATH = "/api/v1/bid-analysis/forecasts"
        const val BEARER = "Bearer header.payload.signature"
        private val PRINCIPAL = AccountPrincipal(42, UUID.fromString("10000000-0000-0000-0000-000000000152"))
        private val ITEM =
            BidForecastListItemResult(
                bidNoticeId = 7,
                noticeName = "합성 공고",
                bidType = BidType.CONSTRUCTION,
                agencyName = null,
                closesAt = OffsetDateTime.parse("2026-11-03T01:00:00Z"),
                forecast =
                    BidForecastListItemResult.Forecast(
                        baseAmount = BigDecimal("100000000"),
                        recommended =
                            BidForecastResult.Bid(
                                rate = BigDecimal("100.9312"),
                                bidAmount = BigDecimal("90838080"),
                                firstPlaceProbability = BigDecimal("0.050000"),
                                averageMultiple = BigDecimal("2.50"),
                                belowMinimumProbability = BigDecimal("0.090000"),
                            ),
                        expectedCompanyCount = 49,
                        expectedCompanyCountLow = 20,
                        expectedCompanyCountHigh = 120,
                    ),
            )
    }
}
