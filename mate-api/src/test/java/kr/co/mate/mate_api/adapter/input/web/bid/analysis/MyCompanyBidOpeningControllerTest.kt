package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.MyCompanyBidOpeningQueryUseCase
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
import java.util.UUID

@WebMvcTest(MyCompanyBidOpeningController::class)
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
class MyCompanyBidOpeningControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var useCase: MyCompanyBidOpeningQueryUseCase

    @Test
    fun `로그인하지 않으면 우리 회사 결과를 찾기 전에 401이다`() {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized)

        verifyNoInteractions(useCase)
    }

    @Test
    fun `로그인한 계정의 회사 결과를 저장하지 않는 응답으로 돌려준다`() {
        givenAuthentication()
        `when`(useCase.getMyCompany(ACCOUNT_ID, OPENING)).thenReturn(COMPANY)

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.company.companyName").value("우리"))
            .andExpect(jsonPath("$.data.company.belowMinimumOrder").value(1))
            .andExpect(jsonPath("$.data.company.combinationCount").value(364))
    }

    @Test
    fun `회사가 없거나 겨루지 않은 개찰은 빈 company로 답한다`() {
        givenAuthentication()

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.company").value(nullValue()))
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(any() ?: AccessAuthenticationCommand("placeholder"))
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        const val TOKEN = "header.payload.signature"
        const val PATH = "/api/v1/bid-analysis/bid-notices/7/bid-results/8/my-company"
        private val OPENING = BidOpeningQuery(bidNoticeId = 7, bidResultId = 8)
        private val PRINCIPAL = AccountPrincipal(ACCOUNT_ID, UUID.fromString("10000000-0000-0000-0000-000000000151"))
        private val COMPANY =
            BidOpeningCompanyResult(
                openingRank = null,
                bidderId = null,
                companyName = "우리",
                ceoName = "대표",
                bidAmount = BigDecimal("90100000"),
                bidRate = BigDecimal("100.1111"),
                position = BidAmountPosition.BELOW_MINIMUM,
                belowMinimumOrder = 1,
                combinationCount = 364,
                sameAmountCompanyCount = 1,
                firstPlaceProbability = BigDecimal("0.266667"),
                averageMultiple = BigDecimal("1.33"),
                resultRemark = "낙찰하한선 미달",
            )
    }
}
