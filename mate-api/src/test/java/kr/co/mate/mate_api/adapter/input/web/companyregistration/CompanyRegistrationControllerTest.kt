package kr.co.mate.mate_api.adapter.input.web.companyregistration

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisteredCompanyResult
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationMode
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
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
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

@WebMvcTest(CompanyRegistrationController::class)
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
class CompanyRegistrationControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var registerUseCase: RegisterVerifiedCompanyUseCase

    @Test
    fun `JWT가 없으면 회사 등록 use case 전에 공통 401을 반환한다`() {
        mockMvc
            .perform(
                post(PATH)
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(REQUEST),
            ).andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))

        verifyNoInteractions(registerUseCase)
    }

    @Test
    fun `ACTIVE Account는 증명서 밖 보강정보와 선택값으로 회사와 최초 ADMIN을 201 생성한다`() {
        givenAuthentication()
        var received: RegisterVerifiedCompanyCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RegisteredCompanyResult(
                11L,
                22L,
                CompanyRole.ADMIN,
                CompanyDocumentVersionStatus.VERIFIED,
                33L,
                "대표자",
                true,
                CompanyVerificationStatus.VERIFIED,
                CompanyRegistrationMode.CREATED,
            )
        }.`when`(registerUseCase).register(anyRegisterCommand())

        val response =
            mockMvc
                .perform(
                    post(PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(REQUEST_WITH_PREFERENCE),
                ).andExpect(status().isCreated)
                .andExpect(jsonPath("$.isSuccess").value(true))
                .andExpect(jsonPath("$.data.companyId").value(11))
                .andExpect(jsonPath("$.data.membershipId").value(22))
                .andExpect(jsonPath("$.data.role").value("ADMIN"))
                .andExpect(jsonPath("$.data.documentStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.data.verificationStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.data.registrationMode").value("CREATED"))
                .andReturn()

        assertThat(received?.accountId).isEqualTo(42L)
        assertThat(received?.proposalId).isEqualTo(PROPOSAL_ID)
        assertThat(received?.documentId).isEqualTo(DOCUMENT_ID)
        assertThat(received?.versionId).isEqualTo(VERSION_ID)
        assertThat(received?.telephoneNumber).isEqualTo("02-0000-0000")
        assertThat(received?.primaryIndustryCode).isEqualTo("4991")
        assertThat(received?.preferredBidNoticeAmountRange)
            .isEqualTo(PreferredBidNoticeAmountRange.FROM_100_MILLION_TO_500_MILLION)
        assertThat(received?.representative).isTrue()
        assertThat(received?.positionName).isNull()
        assertThat(response.response.contentAsString)
            .doesNotContain("businessNumber", "representativeName", "openingDate", "requestDigest", "replayed")
    }

    @Test
    fun `현재 회사 인증은 직급을 다시 선택하지 않고 요청한 회사로 전환한다`() {
        givenAuthentication()
        var received: RegisterVerifiedCompanyCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RegisteredCompanyResult(
                11L,
                22L,
                CompanyRole.ADMIN,
                CompanyDocumentVersionStatus.VERIFIED,
                33L,
                "매니저",
                false,
                CompanyVerificationStatus.VERIFIED,
                CompanyRegistrationMode.CONVERTED,
            )
        }.`when`(registerUseCase).register(anyRegisterCommand())
        val request =
            """
            {
              "proposalId":"$PROPOSAL_ID",
              "documentId":"$DOCUMENT_ID",
              "versionId":"$VERSION_ID",
              "revision":1,
              "primaryIndustryCode":"4991",
              "conflictChoice":"REUSE_EXISTING",
              "verifyCurrentCompanyId":11
            }
            """.trimIndent()

        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(request),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.registrationMode").value("CONVERTED"))
            .andExpect(jsonPath("$.data.positionName").value("매니저"))

        assertThat(received?.verifyCurrentCompanyId).isEqualTo(11L)
        assertThat(received?.representative).isNull()
        assertThat(received?.positionName).isNull()
    }

    @Test
    fun `구형 등록 요청이 새 선택 필드를 생략하면 null command로 전달한다`() {
        givenAuthentication()
        var received: RegisterVerifiedCompanyCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RegisteredCompanyResult(
                11L,
                22L,
                CompanyRole.ADMIN,
                CompanyDocumentVersionStatus.VERIFIED,
                33L,
                "대표자",
                true,
                CompanyVerificationStatus.VERIFIED,
                CompanyRegistrationMode.CONVERTED,
            )
        }.`when`(registerUseCase).register(anyRegisterCommand())

        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(REQUEST),
            ).andExpect(status().isCreated)

        assertThat(received?.preferredBidNoticeAmountRange).isNull()
        assertThat(received?.businessNumberCorrectionChoice).isNull()
    }

    @Test
    fun `정정 대상 번호가 이미 인증됐으면 기존 회사 가입 흐름이 읽는 409 오류를 반환한다`() {
        givenAuthentication()
        doAnswer { throw MateException(AccountBusinessConnectionErrorCode.COMPANY_ALREADY_VERIFIED) }
            .`when`(registerUseCase)
            .register(anyRegisterCommand())

        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(REQUEST),
            ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value(AccountBusinessConnectionErrorCode.COMPANY_ALREADY_VERIFIED.code))
    }

    @Test
    fun `현재 회사 인증에서 업종 합계가 100개를 넘으면 전용 400 오류를 반환한다`() {
        givenAuthentication()
        doAnswer { throw MateException(CompanyRegistrationErrorCode.INDUSTRY_LIMIT_EXCEEDED) }
            .`when`(registerUseCase)
            .register(anyRegisterCommand())

        mockMvc
            .perform(authorizedPost(REQUEST))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("COMPANY_REGISTRATION_INDUSTRY_LIMIT_EXCEEDED"))
    }

    @Test
    fun `등록 선호를 명시적 null로 보내도 null command로 전달한다`() {
        givenAuthentication()
        var received: RegisterVerifiedCompanyCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RegisteredCompanyResult(
                11L,
                22L,
                CompanyRole.ADMIN,
                CompanyDocumentVersionStatus.VERIFIED,
                33L,
                "대표자",
                true,
                CompanyVerificationStatus.VERIFIED,
                CompanyRegistrationMode.CREATED,
            )
        }.`when`(registerUseCase).register(anyRegisterCommand())

        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(REQUEST_WITH_PREFERENCE.replace("\"FROM_100_MILLION_TO_500_MILLION\"", "null")),
            ).andExpect(status().isCreated)

        assertThat(received?.preferredBidNoticeAmountRange).isNull()
    }

    @Test
    fun `알 수 없는 선호 enum은 use case 전에 400을 반환한다`() {
        givenAuthentication()

        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(REQUEST_WITH_PREFERENCE.replace("FROM_100_MILLION_TO_500_MILLION", "CUSTOM")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))

        verifyNoInteractions(registerUseCase)
    }

    @Test
    fun `등록 선호는 문자열 외 JSON 값을 enum ordinal로 coercion하지 않고 400으로 거부한다`() {
        givenAuthentication()
        val invalidValues = listOf("0", "true", "{}", "[]")

        invalidValues.forEach { invalidValue ->
            mockMvc
                .perform(
                    post(PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            REQUEST_WITH_PREFERENCE.replace(
                                "\"FROM_100_MILLION_TO_500_MILLION\"",
                                invalidValue,
                            ),
                        ),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))
        }

        verifyNoInteractions(registerUseCase)
    }

    @Test
    fun `필수 업종 code가 blank이면 use case 전에 400을 반환한다`() {
        givenAuthentication()

        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(REQUEST.replace("4991", " ")),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(registerUseCase)
    }

    @Test
    fun `확정한 주력과 업종 목록 및 직접 입력한 실적과 인증을 등록 요청에 전달한다`() {
        givenAuthentication()
        var received: RegisterVerifiedCompanyCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RegisteredCompanyResult(
                11L,
                22L,
                CompanyRole.ADMIN,
                CompanyDocumentVersionStatus.VERIFIED,
                33L,
                "대표자",
                true,
                CompanyVerificationStatus.VERIFIED,
                CompanyRegistrationMode.CREATED,
            )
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
        assertThat(manual.publicCertifications)
            .isEqualTo(mapOf(ProcurementCompanyCertificationType.WOMEN_OWNED to true))
    }

    @Test
    fun `manualProfile의 시공능력평가가 수기 API 형식 검증에 어긋나면 use case 전에 400이다`() {
        givenAuthentication()

        mockMvc
            .perform(authorizedPost(manualRequest("-1")))
            .andExpect(status().isBadRequest)

        verifyNoInteractions(registerUseCase)
    }

    @Test
    fun `평가액과 별도 대표 면허 답변을 함께 보내면 등록 전에 거부한다`() {
        givenAuthentication()
        val body =
            manualRequest("1500000000").replace(
                """"constructionCapability":""",
                """"representativeLicense":false,"constructionCapability":""",
            )

        mockMvc.perform(authorizedPost(body)).andExpect(status().isBadRequest)

        verifyNoInteractions(registerUseCase)
    }

    @Test
    fun `평가액 없이 답한 대표 면허가 문자열이나 숫자라면 등록 전에 400을 반환한다`() {
        givenAuthentication()
        for (value in listOf("\"true\"", "1", "0")) {
            val body =
                REQUEST.replace(
                    """"positionName":null""",
                    """"positionName":null,"manualProfile":{"representativeLicense":$value}""",
                )
            mockMvc.perform(authorizedPost(body)).andExpect(status().isBadRequest)
        }

        verifyNoInteractions(registerUseCase)
    }

    private fun authorizedPost(body: String) =
        post(PATH)
            .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
            .header("Idempotency-Key", IDEMPOTENCY_KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body)

    private fun manualRequest(amountKrw: String): String =
        REQUEST.replace(
            "\"positionName\":null",
            "\"positionName\":null,\n" +
                "  \"industryCodes\":[\"1440\",\"4991\"],\n" +
                "  \"manualProfile\":{\"constructionCapability\":{\"industryId\":7,\"assessmentSubjectName\":\"금속창호공사업\"," +
                "\"amountKrw\":$amountKrw,\"assessmentYear\":null,\"representativeLicense\":null}," +
                "\"publicCertifications\":{\"WOMEN_OWNED\":true}}",
        )

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyRegisterCommand(): RegisterVerifiedCompanyCommand {
        any<RegisterVerifiedCompanyCommand>()
        return RegisterVerifiedCompanyCommand(
            1L,
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            "4991",
            null,
            true,
            null,
        )
    }

    private companion object {
        const val PATH = "/api/v1/company-registrations"
        const val ACCESS_TOKEN = "header.payload.signature"
        const val IDEMPOTENCY_KEY = "00000000-0000-0000-0000-000000000064"
        val PROPOSAL_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000064")
        val DOCUMENT_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000064")
        val VERSION_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000064")
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("40000000-0000-0000-0000-000000000064"))
        val REQUEST =
            """
            {
              "proposalId":"$PROPOSAL_ID",
              "documentId":"$DOCUMENT_ID",
              "versionId":"$VERSION_ID",
              "revision":1,
              "telephoneNumber":"02-0000-0000",
              "primaryIndustryCode":"4991",
              "representative":true,
              "positionName":null
            }
            """.trimIndent()
        val REQUEST_WITH_PREFERENCE =
            REQUEST.replace(
                "\"primaryIndustryCode\":\"4991\"",
                "\"primaryIndustryCode\":\"4991\",\n" +
                    "  \"preferredBidNoticeAmountRange\":\"FROM_100_MILLION_TO_500_MILLION\"",
            )
    }
}
