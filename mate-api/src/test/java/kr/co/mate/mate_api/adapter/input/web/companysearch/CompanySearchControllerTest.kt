package kr.co.mate.mate_api.adapter.input.web.companysearch

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchPageResult
import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchQuery
import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchResult
import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchUseCase
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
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
import java.util.UUID

@WebMvcTest(CompanySearchController::class)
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
class CompanySearchControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var useCase: CompanySearchUseCase

    @Test
    fun `authenticated search returns no-store page with verification status`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer {
            CompanySearchPageResult(
                listOf(CompanySearchResult(2L, "메이트", "1234567890", "서울", CompanyVerificationStatus.UNVERIFIED, "김*찬")),
                0,
                20,
                1,
            )
        }.`when`(useCase).search(anyQuery())

        mockMvc
            .perform(get("/api/v1/companies/search").header(HttpHeaders.AUTHORIZATION, "Bearer token").queryParam("query", "메이트"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.content[0].verificationStatus").value("UNVERIFIED"))
            .andExpect(jsonPath("$.data.content[0].maskedRepresentativeName").value("김*찬"))
            .andExpect(jsonPath("$.data.content[0].representativeName").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.data.content[0].primaryIndustryName").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.data.content[0].members").doesNotExist())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyQuery(): CompanySearchQuery {
        any<CompanySearchQuery>()
        return CompanySearchQuery("메이트", 0, 20)
    }

    private companion object {
        val PRINCIPAL = AccountPrincipal(1L, UUID.fromString("00000000-0000-0000-0000-000000000150"))
    }
}
