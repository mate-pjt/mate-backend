package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderRankingResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderRankingUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderSearchResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderSearchUseCase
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
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

@WebMvcTest(BidderDirectoryController::class)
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
class BidderDirectoryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var rankings: BidderRankingUseCase

    @MockitoBean
    private lateinit var bidders: BidderSearchUseCase

    @Test
    fun `로그인하지 않으면 순위도 검색도 401이다`() {
        mockMvc.perform(get("$PATH/bidder-rankings")).andExpect(status().isUnauthorized)
        mockMvc.perform(search("""{"keyword":"한빛"}""")).andExpect(status().isUnauthorized)

        verifyNoInteractions(rankings, bidders)
    }

    @Test
    fun `고른 기간과 업무의 순위를 돌려준다`() {
        givenAuthentication()
        `when`(rankings.getRanking(BidAnalysisPeriodQuery(months = 12, BidType.GOODS))).thenReturn(RANKING)
        `when`(rankings.getRanking(BidAnalysisPeriodQuery(months = 3, bidType = null))).thenReturn(RANKING.copy(bidders = emptyList()))

        mockMvc
            .perform(get("$PATH/bidder-rankings?months=12&bidType=GOODS").header(HttpHeaders.AUTHORIZATION, BEARER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.from").value("2026-10-19"))
            .andExpect(jsonPath("$.data.minimumBidCount").value(100))
            .andExpect(jsonPath("$.data.bidders[0].rank").value(1))
            .andExpect(jsonPath("$.data.bidders[0].mainRegion").value(nullValue()))
            .andExpect(jsonPath("$.data.bidders[0].averageMultiple").value(1.67))
        mockMvc
            .perform(get("$PATH/bidder-rankings").header(HttpHeaders.AUTHORIZATION, BEARER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.bidders").isEmpty)
    }

    @Test
    fun `검색어는 본문으로 받고 사업자번호를 돌려주지 않는다`() {
        givenAuthentication()
        `when`(bidders.search("한빛")).thenReturn(listOf(BidderSearchResult(7, "한빛", "대전광역시", bidCount = 12)))

        mockMvc
            .perform(search("""{"keyword":"한빛"}""").header(HttpHeaders.AUTHORIZATION, BEARER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].bidderId").value(7))
            .andExpect(jsonPath("$.data[0].companyName").value("한빛"))
            .andExpect(jsonPath("$.data[0].bidCount").value(12))
            .andExpect(jsonPath("$.data[0].businessNumber").doesNotExist())
        mockMvc.perform(search("{}").header(HttpHeaders.AUTHORIZATION, BEARER)).andExpect(status().isBadRequest)
    }

    private fun search(body: String): MockHttpServletRequestBuilder =
        post("$PATH/bidder-searches").contentType(MediaType.APPLICATION_JSON).content(body)

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(any() ?: AccessAuthenticationCommand("placeholder"))
    }

    private companion object {
        const val BEARER = "Bearer header.payload.signature"
        const val PATH = "/api/v1/bid-analysis"
        private val PRINCIPAL = AccountPrincipal(42, UUID.fromString("10000000-0000-0000-0000-000000000152"))
        private val RANKING =
            BidderRankingResult(
                from = LocalDate.parse("2026-10-19"),
                to = LocalDate.parse("2026-12-24"),
                minimumBidCount = 100,
                bidders =
                    listOf(
                        BidderRankingResult.Bidder(
                            rank = 1,
                            bidderId = 7,
                            companyName = "한빛",
                            mainRegion = null,
                            bidCount = 120,
                            firstPlaceCount = 3,
                            expectedFirstPlaceCount = BigDecimal("2.6667"),
                            averageFirstPlaceCount = BigDecimal("1.6000"),
                            averageMultiple = BigDecimal("1.67"),
                        ),
                    ),
            )
    }
}
