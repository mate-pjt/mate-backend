package kr.co.mate.mate_api.adapter.input.web.testfixture

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.service.testfixture.TestFixtureCertificateQueryService
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCertificateCatalog
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

@WebMvcTest(TestFixtureCertificateController::class)
@AutoConfigureMockMvc
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    UserApiSecurityConfiguration::class,
    TestFixtureCertificateControllerTest.FixtureBeans::class,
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
class TestFixtureCertificateControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @Test
    fun `로그인하지 않으면 테스트 증명서 목록을 주지 않는다`() {
        mockMvc
            .perform(get(PATH))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))
    }

    @Test
    fun `목록은 증명서별 시나리오와 내려받기 경로, 파일 해시를 준다`() {
        givenAuthentication()
        val c01 = TestFixtureCertificateCatalog.findById("C01")!!

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, BEARER))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data[0].certificateId").value("C01"))
            .andExpect(jsonPath("$.data[0].businessNumber").value("0000000015"))
            .andExpect(jsonPath("$.data[0].ocrResult").value("SUCCEEDED"))
            .andExpect(jsonPath("$.data[0].sha256").value(c01.sha256))
            .andExpect(jsonPath("$.data[0].downloadPath").value("/api/v1/test-fixtures/certificates/C01/file"))
            .andExpect(jsonPath("$.data[12].ocrResult").value("DOCUMENT_TYPE_MISMATCH"))
    }

    @Test
    fun `PDF 내려받기는 목록의 해시와 같은 바이트를 첨부 파일로 준다`() {
        givenAuthentication()
        val c01 = TestFixtureCertificateCatalog.findById("C01")!!

        mockMvc
            .perform(get("$PATH/C01/file").header(HttpHeaders.AUTHORIZATION, BEARER))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/pdf"))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"mate-test-certificate-C01.pdf\""))
            .andExpect(content().bytes(c01.pdf))
    }

    @Test
    fun `없는 증명서 식별자는 404를 준다`() {
        givenAuthentication()

        mockMvc
            .perform(get("$PATH/C99/file").header(HttpHeaders.AUTHORIZATION, BEARER))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value(GlobalErrorCode.RESOURCE_NOT_FOUND.code))
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    /** 테스트 회사 기능은 dev 프로필에서만 켜지므로, 이 테스트에서는 controller를 직접 bean으로 등록해 프로필 조건을 건너뛴다. */
    @TestConfiguration
    class FixtureBeans {
        @Bean
        fun testFixtureCertificateController(): TestFixtureCertificateController {
            val service = TestFixtureCertificateQueryService()
            return TestFixtureCertificateController(service, service)
        }
    }

    private companion object {
        const val PATH = "/api/v1/test-fixtures/certificates"
        const val BEARER = "Bearer header.payload.signature"
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("20000000-0000-0000-0000-000000000062"))
    }
}
