package kr.co.mate.mate_api.adapter.input.web.companyprofile

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentStepResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfileAdminRefreshRunCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfileAdminRefreshRunUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileEnrichmentRunStatusCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileEnrichmentRunStatusUseCase
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileEnrichmentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyProfileEnrichmentRunController::class)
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
class CompanyProfileEnrichmentRunControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var createUseCase: CreateCompanyProfileAdminRefreshRunUseCase

    @MockitoBean
    private lateinit var statusUseCase: GetCompanyProfileEnrichmentRunStatusUseCase

    @Test
    fun `JWT가 없으면 refresh use case 전에 401이다`() {
        mockMvc
            .perform(post(PATH).header("Idempotency-Key", IDEMPOTENCY_KEY))
            .andExpect(status().isUnauthorized)
        verifyNoInteractions(createUseCase)
    }

    @Test
    fun `authorized refresh는 202이고 polling 응답은 source와 failure 정보를 노출하지 않는다`() {
        givenAuthentication()
        doAnswer { RESULT }.`when`(createUseCase).create(anyCreateCommand())
        doAnswer { RESULT }.`when`(statusUseCase).get(anyStatusCommand())

        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY),
            ).andExpect(status().isAccepted)
            .andExpect(
                header().string(
                    HttpHeaders.CACHE_CONTROL,
                    "no-store",
                ),
            ).andExpect(jsonPath("$.data.id").value(RUN_ID.toString()))

        val body =
            mockMvc
                .perform(get("$PATH/$RUN_ID").header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
                .andExpect(status().isOk)
                .andExpect(
                    header().string(
                        HttpHeaders.CACHE_CONTROL,
                        "no-store",
                    ),
                ).andExpect(jsonPath("$.data.completedSteps").value(1))
                .andExpect(jsonPath("$.data.steps[0].nextAttemptAt").doesNotExist())
                .andReturn()
                .response
                .contentAsString
        assertThat(body).doesNotContain(
            "failureCategory",
            "businessNumber",
            "companyName",
            "idempotencyKey",
            "sourceData",
            "rawValue",
        )
    }

    @Test
    fun `non admin은 403이고 authorized cross-company run은 동일한 404다`() {
        givenAuthentication()
        doAnswer { throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) }
            .`when`(createUseCase)
            .create(anyCreateCommand())
        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY),
            ).andExpect(status().isForbidden)

        doAnswer { throw MateException(CompanyProfileEnrichmentErrorCode.RUN_NOT_FOUND) }
            .`when`(statusUseCase)
            .get(anyStatusCommand())
        mockMvc
            .perform(get("$PATH/$RUN_ID").header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            .andExpect(status().isNotFound)
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyCreateCommand(): CreateCompanyProfileAdminRefreshRunCommand {
        any<CreateCompanyProfileAdminRefreshRunCommand>()
        return CreateCompanyProfileAdminRefreshRunCommand(1L, 1L, UUID.randomUUID())
    }

    private fun anyStatusCommand(): GetCompanyProfileEnrichmentRunStatusCommand {
        any<GetCompanyProfileEnrichmentRunStatusCommand>()
        return GetCompanyProfileEnrichmentRunStatusCommand(1L, 1L, UUID.randomUUID())
    }

    private companion object {
        const val ACCESS_TOKEN = "header.payload.signature"
        const val IDEMPOTENCY_KEY = "00000000-0000-0000-0000-000000000058"
        const val PATH = "/api/v1/companies/77/profile-enrichment-runs"
        val RUN_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000058")
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("20000000-0000-0000-0000-000000000058"))
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00Z")
        val RESULT =
            CompanyProfileEnrichmentRunResult(
                id = RUN_ID,
                triggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
                status = CompanyProfileEnrichmentRunStatus.RUNNING,
                totalSteps = 3,
                completedSteps = 1,
                steps =
                    listOf(
                        CompanyProfileEnrichmentStepResult(
                            CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
                            CompanyProfileEnrichmentStepStatus.SUCCESS,
                            1,
                            null,
                            NOW,
                        ),
                        CompanyProfileEnrichmentStepResult(
                            CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
                            CompanyProfileEnrichmentStepStatus.PENDING,
                            0,
                            NOW.plusSeconds(5),
                            null,
                        ),
                        CompanyProfileEnrichmentStepResult(
                            CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE,
                            CompanyProfileEnrichmentStepStatus.PENDING,
                            0,
                            NOW.plusSeconds(5),
                            null,
                        ),
                    ),
                startedAt = NOW.minusSeconds(1),
                completedAt = null,
                createdAt = NOW.minusSeconds(1),
                updatedAt = NOW,
            )
    }
}
