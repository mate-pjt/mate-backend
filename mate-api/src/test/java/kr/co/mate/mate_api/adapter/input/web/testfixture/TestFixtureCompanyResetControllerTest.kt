package kr.co.mate.mate_api.adapter.input.web.testfixture

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureCompanyResetCommand
import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureCompanyResetOutcome
import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureCompanyResetPort
import kr.co.mate.mate_api.application.service.testfixture.TestFixtureCompanyResetService
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCertificateCatalog
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCompanyCatalog
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

@WebMvcTest(TestFixtureCompanyResetController::class)
@AutoConfigureMockMvc
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    UserApiSecurityConfiguration::class,
    TestFixtureCompanyResetControllerTest.FixtureBeans::class,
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
class TestFixtureCompanyResetControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var resetPort: TestFixtureCompanyResetPort

    @Test
    fun `로그인하지 않으면 초기화하지 않는다`() {
        mockMvc
            .perform(post(PATH))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))

        verifyNoInteractions(resetPort)
    }

    @Test
    fun `모든 테스트 번호와 가짜 증명서 해시로 지우고 테이블 이름 순서로 삭제 건수를 준다`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer { TestFixtureCompanyResetOutcome(mapOf("companies" to 2, "business_identities" to 1, "company_documents" to 3)) }
            .`when`(resetPort)
            .deleteAll(anyResetCommand())

        mockMvc
            .perform(post(PATH).header(HttpHeaders.AUTHORIZATION, BEARER))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.deletedCompanyCount").value(2))
            .andExpect(jsonPath("$.data.deletedRowCount").value(6))
            .andExpect(jsonPath("$.data.deletedRows[0].table").value("business_identities"))
            .andExpect(jsonPath("$.data.deletedRows[1].table").value("companies"))
            .andExpect(jsonPath("$.data.deletedRows[2].count").value(3))

        val command = ArgumentCaptor.forClass(TestFixtureCompanyResetCommand::class.java)
        verify(resetPort).deleteAll(capture(command))
        assertThat(command.value.businessNumbers)
            .containsExactlyInAnyOrderElementsOf(TestFixtureCompanyCatalog.companies.map { it.businessNumber })
        assertThat(command.value.certificateSha256s)
            .containsExactlyInAnyOrderElementsOf(TestFixtureCertificateCatalog.certificates.map { it.sha256 })
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun capture(captor: ArgumentCaptor<TestFixtureCompanyResetCommand>): TestFixtureCompanyResetCommand {
        captor.capture()
        return TestFixtureCompanyResetCommand(emptySet(), emptySet())
    }

    private fun anyResetCommand(): TestFixtureCompanyResetCommand {
        any<TestFixtureCompanyResetCommand>()
        return TestFixtureCompanyResetCommand(emptySet(), emptySet())
    }

    /** 테스트 회사 기능은 dev 프로필에서만 켜지므로, 이 테스트에서는 controller를 직접 bean으로 등록해 프로필 조건을 건너뛴다. */
    @TestConfiguration
    class FixtureBeans {
        @Bean
        fun testFixtureCompanyResetController(resetPort: TestFixtureCompanyResetPort) =
            TestFixtureCompanyResetController(TestFixtureCompanyResetService(resetPort))
    }

    private companion object {
        const val PATH = "/api/v1/test-fixtures/company-resets"
        const val BEARER = "Bearer header.payload.signature"
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("20000000-0000-0000-0000-000000000062"))
    }
}
