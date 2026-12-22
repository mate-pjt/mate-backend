package kr.co.mate.mate_api.adapter.input.web.testfixture

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.service.testfixture.TestFixtureCompanyQueryService
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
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

@WebMvcTest(TestFixtureCompanyController::class)
@AutoConfigureMockMvc
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    UserApiSecurityConfiguration::class,
    TestFixtureCompanyControllerTest.FixtureBeans::class,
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
class TestFixtureCompanyControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @Test
    fun `로그인하지 않으면 테스트 회사 목록을 주지 않는다`() {
        mockMvc
            .perform(get(PATH))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))
    }

    @Test
    fun `로그인한 계정은 시나리오별 테스트 사업자번호와 기대 결과를 받는다`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer header.payload.signature"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data[0].businessNumber").value("0000000015"))
            .andExpect(jsonPath("$.data[0].businessStatus").value("CONTINUING"))
            .andExpect(jsonPath("$.data[0].naraRegistration").value("REGISTERED"))
            .andExpect(jsonPath("$.data[0].openingDate").value("2015-03-02"))
            .andExpect(jsonPath("$.data[0].industries[0].code").value("0003"))
            .andExpect(jsonPath("$.data[3].naraRegistration").value("NOT_REGISTERED"))
            .andExpect(jsonPath("$.data[3].companyName").value(nullValue()))
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    /** 테스트 회사 기능은 dev 프로필에서만 켜지므로, 이 테스트에서는 controller를 직접 bean으로 등록해 프로필 조건을 건너뛴다. */
    @TestConfiguration
    class FixtureBeans {
        @Bean
        fun testFixtureCompanyController() = TestFixtureCompanyController(TestFixtureCompanyQueryService())
    }

    private companion object {
        const val PATH = "/api/v1/test-fixtures/companies"
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("20000000-0000-0000-0000-000000000062"))
    }
}
