package kr.co.mate.mate_api.adapter.input.web.companyregistration

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentStepResult
import kr.co.mate.mate_api.application.port.input.companyregistration.AccountBusinessConnectionPrimaryIndustryResult
import kr.co.mate.mate_api.application.port.input.companyregistration.AccountBusinessConnectionResult
import kr.co.mate.mate_api.application.port.input.companyregistration.ClearCurrentAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCurrentAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyCapabilityResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyCertificationResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyProfileResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyProfileSource
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupRegisteredIndustryResult
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(AccountBusinessConnectionController::class)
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
class AccountBusinessConnectionControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var createUseCase: CreateAccountBusinessConnectionUseCase

    @MockitoBean
    private lateinit var getUseCase: GetCurrentAccountBusinessConnectionUseCase

    @MockitoBean
    private lateinit var clearUseCase: ClearCurrentAccountBusinessConnectionUseCase

    @Test
    fun `JWT가 없으면 번호-only 연결 use case 전에 공통 401을 반환한다`() {
        mockMvc
            .perform(
                post(PATH)
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(REQUEST),
            ).andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))

        verifyNoInteractions(createUseCase)
    }

    @Test
    fun `ACTIVE Account는 사업자번호만으로 201 연결 응답을 받는다`() {
        givenAuthentication()
        var received: CreateAccountBusinessConnectionCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RESULT
        }.`when`(createUseCase).create(anyCreateCommand())

        val response =
            mockMvc
                .perform(
                    post(PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(REQUEST),
                ).andExpect(status().isCreated)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.connectionId").value(CONNECTION_ID.toString()))
                .andExpect(jsonPath("$.data.businessNumber").value("1234567891"))
                .andExpect(jsonPath("$.data.verificationStatus").value("UNVERIFIED"))
                .andExpect(jsonPath("$.data.businessStatus").isEmpty)
                .andExpect(jsonPath("$.data.enrichmentStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.primaryIndustry.code").value("4991"))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries.length()").value(2))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[0].industryId").value(7))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[0].code").value("4991"))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[0].name").value("금속창호공사업"))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[1].industryId").value(8))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[1].code").value("1440"))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[1].name").value("토공사업"))
                .andExpect(jsonPath("$.data.companyProfile.representativeName").isEmpty)
                .andExpect(jsonPath("$.data.companyProfile.telephoneNumber").isEmpty)
                .andExpect(jsonPath("$.data.companyProfile.capability.assessmentYear").isEmpty)
                .andExpect(jsonPath("$.data.enrichmentRun.steps[0].type").value("NARA_REGISTERED_INDUSTRIES"))
                .andExpect(jsonPath("$.data.enrichmentRun.steps[1].type").value("G2B_CAPABILITY_REPORT"))
                .andExpect(jsonPath("$.data.enrichmentRun.steps[2].type").value("PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE"))
                .andReturn()

        assertThat(received?.accountId).isEqualTo(42L)
        assertThat(received?.idempotencyKey).isEqualTo(UUID.fromString(IDEMPOTENCY_KEY))
        assertThat(received?.rawBusinessNumber).isEqualTo("123-45-67891")
        assertThat(response.response.contentAsString).doesNotContain("테스트대표", "02-0000-0000")
    }

    @Test
    fun `현재 연결 조회와 해제는 인증 principal Account만 사용한다`() {
        givenAuthentication()
        doAnswer { RESULT.copy(businessStatus = NtsBusinessStatus.CLOSED) }.`when`(getUseCase).get(42L)

        mockMvc
            .perform(get("$PATH/current").header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.connectionStatus").value("ACTIVE"))
            .andExpect(jsonPath("$.data.businessStatus").value("CLOSED"))

        mockMvc
            .perform(delete("$PATH/current").header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("businessNumber"))))

        verify(clearUseCase).clear(42L, null)
    }

    @Test
    fun `지정한 연결 해제는 인증된 계정과 경로의 연결 ID를 사용한다`() {
        givenAuthentication()

        mockMvc
            .perform(delete("$PATH/$CONNECTION_ID").header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))

        verify(clearUseCase).clear(42L, CONNECTION_ID)
    }

    @Test
    fun `다른 연결이 활성 상태면 해제 요청에 연결 충돌 오류를 반환한다`() {
        givenAuthentication()
        doThrow(MateException(AccountBusinessConnectionErrorCode.CONNECTION_CONFLICT))
            .`when`(clearUseCase)
            .clear(42L, CONNECTION_ID)

        mockMvc
            .perform(delete("$PATH/$CONNECTION_ID").header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("ACCOUNT_BUSINESS_CONNECTION_CONFLICT"))
            .andExpect(jsonPath("$.data").doesNotExist())
    }

    @Test
    fun `연결 ID가 UUID가 아니면 해제 전에 입력 오류를 반환한다`() {
        givenAuthentication()

        mockMvc
            .perform(delete("$PATH/invalid").header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))

        verifyNoInteractions(clearUseCase)
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyCreateCommand(): CreateAccountBusinessConnectionCommand {
        any<CreateAccountBusinessConnectionCommand>()
        return CreateAccountBusinessConnectionCommand(1, UUID.randomUUID(), "1234567891")
    }

    private companion object {
        const val PATH = "/api/v1/account-business-connections"
        const val ACCESS_TOKEN = "header.payload.signature"
        const val IDEMPOTENCY_KEY = "00000000-0000-0000-0000-000000000062"
        const val REQUEST = """{"businessNumber":"123-45-67891"}"""
        val CONNECTION_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000062")
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("20000000-0000-0000-0000-000000000062"))
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T01:00:00Z")
        val RESULT =
            AccountBusinessConnectionResult(
                CONNECTION_ID,
                "1234567891",
                AccountBusinessConnectionStatus.ACTIVE,
                BusinessIdentityStatus.UNVERIFIED,
                AccountBusinessConnectionEnrichmentStatus.SUCCEEDED,
                AccountBusinessConnectionPrimaryIndustryResult(
                    7,
                    "4991",
                    "금속창호·지붕건축물조립공사업",
                    OffsetDateTime.parse("2026-08-13T01:00:01Z"),
                ),
                companyProfile(),
                CompanyProfileEnrichmentRunResult(
                    UUID.fromString("30000000-0000-0000-0000-000000000062"),
                    CompanyProfileEnrichmentTriggerType.SIGNUP,
                    CompanyProfileEnrichmentRunStatus.COMPLETED,
                    3,
                    3,
                    CompanyProfileEnrichmentPolicy.STEP_ORDER.map {
                        CompanyProfileEnrichmentStepResult(it, CompanyProfileEnrichmentStepStatus.NO_DATA, 1, null, NOW)
                    },
                    NOW,
                    NOW,
                    NOW,
                    NOW,
                ),
                OffsetDateTime.parse("2026-08-13T01:00:00Z"),
            )

        fun companyProfile() =
            SignupCompanyProfileResult(
                businessNumber = "1234567891",
                businessNumberSource = SignupCompanyProfileSource.USER_INPUT,
                companyName = null,
                representativeName = null,
                representativeNameSource = null,
                openingDate = null,
                openingDateSource = null,
                baseAddress = null,
                detailAddress = null,
                telephoneNumber = null,
                companyInformationSource = null,
                companyInformationCheckedAt = null,
                primaryIndustry = null,
                primaryIndustrySource = null,
                registeredIndustries =
                    listOf(
                        SignupRegisteredIndustryResult(7L, "4991", "금속창호공사업"),
                        SignupRegisteredIndustryResult(8L, "1440", "토공사업"),
                    ),
                capability =
                    SignupCompanyCapabilityResult(
                        amountKrw = null,
                        assessmentYear = null,
                        representativeLicenseStatus = SignupCompanyEvidenceStatus.UNKNOWN,
                        source = null,
                        sourceSnapshotDate = null,
                    ),
                certifications =
                    ProcurementCompanyCertificationType.entries.associateWith {
                        SignupCompanyCertificationResult(SignupCompanyEvidenceStatus.UNKNOWN, null, null)
                    },
            )
    }
}
