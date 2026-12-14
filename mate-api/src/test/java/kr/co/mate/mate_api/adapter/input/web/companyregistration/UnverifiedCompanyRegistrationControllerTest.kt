package kr.co.mate.mate_api.adapter.input.web.companyregistration

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisteredUnverifiedCompanyResult
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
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
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

@WebMvcTest(UnverifiedCompanyRegistrationController::class)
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
class UnverifiedCompanyRegistrationControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var registerUseCase: RegisterUnverifiedCompanyUseCase

    @Test
    fun `JWT가 없으면 등록 use case 전에 공통 401을 반환한다`() {
        mockMvc
            .perform(post(PATH).header("Idempotency-Key", KEY).contentType(MediaType.APPLICATION_JSON).content(REQUEST))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))

        verifyNoInteractions(registerUseCase)
    }

    @Test
    fun `공개 회사값 없이 connection과 최초 소속 선택만 받아 no-store 201을 반환한다`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        var received: RegisterUnverifiedCompanyCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RegisteredUnverifiedCompanyResult(
                11L,
                22L,
                CompanyRole.ADMIN,
                CompanyVerificationStatus.UNVERIFIED,
                33L,
                "대표자",
                true,
            )
        }.`when`(registerUseCase).register(anyRegisterCommand())

        val response =
            mockMvc
                .perform(
                    post(PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(REQUEST),
                ).andExpect(status().isCreated)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.role").value("ADMIN"))
                .andExpect(jsonPath("$.data.verificationStatus").value("UNVERIFIED"))
                .andReturn()

        assertThat(received?.connectionId).isEqualTo(CONNECTION_ID)
        assertThat(received?.preferredBidNoticeAmountRange).isEqualTo(PreferredBidNoticeAmountRange.ANY)
        assertThat(response.response.contentAsString)
            .doesNotContain("companyName", "businessNumber", "representativeName", "primaryIndustryCode", "replayed")
    }

    @Test
    fun `확정한 주력과 업종 목록 및 직접 입력한 실적과 인증을 등록 요청에 전달한다`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        var received: RegisterUnverifiedCompanyCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RegisteredUnverifiedCompanyResult(11L, 22L, CompanyRole.ADMIN, CompanyVerificationStatus.UNVERIFIED, 33L, "대표자", true)
        }.`when`(registerUseCase).register(anyRegisterCommand())

        mockMvc
            .perform(authorizedPost(manualRequest("1500000000")))
            .andExpect(status().isCreated)

        assertThat(received?.primaryIndustryCode).isEqualTo("4991")
        assertThat(received?.industryCodes).containsExactly("1440", "4991")
        val manual = requireNotNull(received?.manualProfile)
        val capability = requireNotNull(manual.constructionCapability)
        assertThat(capability.industryId).isEqualTo(7L)
        assertThat(capability.assessmentSubjectName).isEqualTo("금속창호공사업")
        assertThat(capability.amountKrw).isEqualByComparingTo("1500000000")
        assertThat(capability.representativeLicense).isNull()
        assertThat(manual.publicCertifications)
            .isEqualTo(
                mapOf(
                    ProcurementCompanyCertificationType.WOMEN_OWNED to true,
                    ProcurementCompanyCertificationType.SOCIAL_ENTERPRISE to null,
                ),
            )
    }

    @Test
    fun `manualProfile의 시공능력평가가 수기 API 형식 검증에 어긋나면 use case 전에 400이다`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())

        mockMvc
            .perform(authorizedPost(manualRequest("-1")))
            .andExpect(status().isBadRequest)

        verifyNoInteractions(registerUseCase)
    }

    @Test
    fun `평가액 없이 대표 면허 미보유를 답해도 금액 없는 수기 답변 그대로 전달한다`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        var received: RegisterUnverifiedCompanyCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RegisteredUnverifiedCompanyResult(11L, 22L, CompanyRole.ADMIN, CompanyVerificationStatus.UNVERIFIED, 33L, "대표자", true)
        }.`when`(registerUseCase).register(anyRegisterCommand())
        val body = """{"connectionId":"$CONNECTION_ID","representative":true,"manualProfile":{"representativeLicense":false}}"""

        mockMvc.perform(authorizedPost(body)).andExpect(status().isCreated)

        val manual = requireNotNull(received?.manualProfile)
        assertThat(manual.representativeLicense).isFalse()
        assertThat(manual.constructionCapability).isNull()
    }

    @Test
    fun `평가액 없이 답한 대표 면허가 문자열이나 숫자라면 등록 전에 400을 반환한다`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        for (value in listOf("\"true\"", "1", "0")) {
            val body = """{"connectionId":"$CONNECTION_ID","representative":true,"manualProfile":{"representativeLicense":$value}}"""
            mockMvc.perform(authorizedPost(body)).andExpect(status().isBadRequest)
        }

        verifyNoInteractions(registerUseCase)
    }

    private fun authorizedPost(body: String) =
        post(PATH)
            .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
            .header("Idempotency-Key", KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body)

    private fun manualRequest(amountKrw: String): String =
        """
        {
          "connectionId":"$CONNECTION_ID",
          "representative":true,
          "primaryIndustryCode":"4991",
          "industryCodes":["1440","4991"],
          "manualProfile":{
            "constructionCapability":{
              "industryId":7,
              "assessmentSubjectName":"금속창호공사업",
              "amountKrw":$amountKrw,
              "assessmentYear":null,
              "representativeLicense":null
            },
            "publicCertifications":{"WOMEN_OWNED":true,"SOCIAL_ENTERPRISE":null}
          }
        }
        """.trimIndent()

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyRegisterCommand(): RegisterUnverifiedCompanyCommand {
        any<RegisterUnverifiedCompanyCommand>()
        return RegisterUnverifiedCompanyCommand(1L, UUID.randomUUID(), UUID.randomUUID(), null, true, null)
    }

    private companion object {
        const val PATH = "/api/v1/unverified-company-registrations"
        const val ACCESS_TOKEN = "header.payload.signature"
        const val KEY = "00000000-0000-0000-0000-000000000147"
        val CONNECTION_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000147")
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("20000000-0000-0000-0000-000000000147"))
        val REQUEST =
            """
            {
              "connectionId":"$CONNECTION_ID",
              "preferredBidNoticeAmountRange":"ANY",
              "representative":true,
              "positionName":null
            }
            """.trimIndent()
    }
}
