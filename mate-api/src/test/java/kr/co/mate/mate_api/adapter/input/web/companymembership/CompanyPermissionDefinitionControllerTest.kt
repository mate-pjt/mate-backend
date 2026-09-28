package kr.co.mate.mate_api.adapter.input.web.companymembership

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPermissionCategoryDefinitionResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPermissionDefinitionItemResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPermissionDefinitionResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPermissionPresetDefinitionResult
import kr.co.mate.mate_api.application.port.input.companymembership.GetCompanyPermissionDefinitionsUseCase
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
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

@WebMvcTest(CompanyPermissionDefinitionController::class)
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
class CompanyPermissionDefinitionControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var useCase: GetCompanyPermissionDefinitionsUseCase

    @Test
    fun `JWT 없이는 registry를 호출하지 않는다`() {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized)
        verifyNoInteractions(useCase)
    }

    @Test
    fun `인증 Account는 회사 소속 없이 v1 category preset shape를 조회한다`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer { result() }.`when`(useCase).get()

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.catalogVersion").value("v1"))
            .andExpect(jsonPath("$.data.categories[0].code").value("COMPANY_INFORMATION"))
            .andExpect(jsonPath("$.data.categories[0].permissions[0].code").value("COMPANY_INFORMATION_VIEW"))
            .andExpect(jsonPath("$.data.presets[0].role").value("VIEWER"))
            .andExpect(jsonPath("$.data.presets[0].permissionCodes[0]").value("COMPANY_INFORMATION_VIEW"))
    }

    private fun result() =
        CompanyPermissionDefinitionResult(
            "v1",
            listOf(
                CompanyPermissionCategoryDefinitionResult(
                    "COMPANY_INFORMATION",
                    "회사 정보",
                    listOf(
                        CompanyPermissionDefinitionItemResult(
                            "COMPANY_INFORMATION_VIEW",
                            "회사 정보 조회",
                            "회사 기본 정보를 조회합니다.",
                        ),
                    ),
                ),
            ),
            listOf(
                CompanyPermissionPresetDefinitionResult(
                    CompanyPermissionPreset.VIEWER,
                    listOf("COMPANY_INFORMATION_VIEW"),
                ),
            ),
        )

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private companion object {
        const val PATH = "/api/v1/company-permission-definitions"
        const val TOKEN = "header.payload.signature"
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("10000000-0000-0000-0000-000000000144"))
    }
}
