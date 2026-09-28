package kr.co.mate.mate_api.adapter.input.web.companypreference

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companypreference.CompanyBidNoticePreferenceResult
import kr.co.mate.mate_api.application.port.input.companypreference.GetCompanyBidNoticePreferenceCommand
import kr.co.mate.mate_api.application.port.input.companypreference.GetCompanyBidNoticePreferenceUseCase
import kr.co.mate.mate_api.application.port.input.companypreference.UpdateCompanyBidNoticePreferenceCommand
import kr.co.mate.mate_api.application.port.input.companypreference.UpdateCompanyBidNoticePreferenceUseCase
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.aMapWithSize
import org.hamcrest.Matchers.nullValue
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

@WebMvcTest(CompanyBidNoticePreferenceController::class)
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
class CompanyBidNoticePreferenceControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var getUseCase: GetCompanyBidNoticePreferenceUseCase

    @MockitoBean
    private lateinit var updateUseCase: UpdateCompanyBidNoticePreferenceUseCase

    @Test
    fun `JWT가 없으면 GET과 PATCH use case 전에 공통 401을 반환한다`() {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized)
        mockMvc
            .perform(patch(PATH).contentType(MediaType.APPLICATION_JSON).content(ANY_REQUEST))
            .andExpect(status().isUnauthorized)

        verifyNoInteractions(getUseCase, updateUseCase)
    }

    @Test
    fun `GET은 미설정 null을 enum 한 필드와 실제 CommonResponse envelope로 반환한다`() {
        givenAuthentication()
        doAnswer { CompanyBidNoticePreferenceResult(null) }.`when`(getUseCase).get(anyGetCommand())

        val body =
            mockMvc
                .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
                .andExpect(status().isOk)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.isSuccess").value(true))
                .andExpect(jsonPath("$.data", aMapWithSize<String, Any>(1)))
                .andExpect(jsonPath("$.data.preferredBidNoticeAmountRange").value(nullValue()))
                .andReturn()
                .response
                .contentAsString

        assertThat(body).doesNotContain("configured", "minimum", "maximum", "label", "options")
    }

    @Test
    fun `GET은 설정된 구체 금액대를 enum 이름 그대로 반환한다`() {
        givenAuthentication()
        doAnswer {
            CompanyBidNoticePreferenceResult(PreferredBidNoticeAmountRange.FROM_500_MILLION_TO_1_BILLION)
        }.`when`(getUseCase).get(anyGetCommand())

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(
                jsonPath("$.data.preferredBidNoticeAmountRange")
                    .value("FROM_500_MILLION_TO_1_BILLION"),
            )
    }

    @Test
    fun `PATCH는 명시적 ANY를 command로 전달하고 갱신 enum을 no-store로 반환한다`() {
        givenAuthentication()
        var received: UpdateCompanyBidNoticePreferenceCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            CompanyBidNoticePreferenceResult(PreferredBidNoticeAmountRange.ANY)
        }.`when`(updateUseCase).update(anyUpdateCommand())

        mockMvc
            .perform(
                patch(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ANY_REQUEST),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data", aMapWithSize<String, Any>(1)))
            .andExpect(jsonPath("$.data.preferredBidNoticeAmountRange").value("ANY"))

        assertThat(received?.accountId).isEqualTo(ACCOUNT_ID)
        assertThat(received?.companyId).isEqualTo(COMPANY_ID)
        assertThat(received?.preferredBidNoticeAmountRange).isEqualTo(PreferredBidNoticeAmountRange.ANY)
    }

    @Test
    fun `PATCH는 key 누락 null unknown과 문자열 외 coercion을 use case 전에 400으로 거부한다`() {
        givenAuthentication()
        val invalidBodies =
            listOf(
                "",
                "{",
                "{}",
                """{"preferredBidNoticeAmountRange":null}""",
                """{"preferredBidNoticeAmountRange":""}""",
                """{"preferredBidNoticeAmountRange":"any"}""",
                """{"preferredBidNoticeAmountRange":" ANY "}""",
                """{"preferredBidNoticeAmountRange":"CUSTOM"}""",
                """{"preferredBidNoticeAmountRange":0}""",
                """{"preferredBidNoticeAmountRange":true}""",
                """{"preferredBidNoticeAmountRange":{}}""",
                """{"preferredBidNoticeAmountRange":[]}""",
            )

        invalidBodies.forEach { body ->
            mockMvc
                .perform(
                    patch(PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))
        }

        verifyNoInteractions(updateUseCase)
    }

    @Test
    fun `타회사 권한 오류와 soft-delete 회사 미존재 오류는 기존 공개 code를 유지한다`() {
        givenAuthentication()
        doAnswer { throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) }
            .`when`(getUseCase)
            .get(anyGetCommand())
        doAnswer { throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND) }
            .`when`(updateUseCase)
            .update(anyUpdateCommand())

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("CM005"))
        mockMvc
            .perform(
                patch(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ANY_REQUEST),
            ).andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("CO001"))
    }

    @Test
    fun `Long으로 binding할 수 없는 회사 ID는 use case 전에 400이다`() {
        givenAuthentication()

        mockMvc
            .perform(get("/api/v1/companies/not-a-number/bid-notice-preferences").header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isBadRequest)

        verifyNoInteractions(getUseCase)
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyGetCommand(): GetCompanyBidNoticePreferenceCommand {
        any<GetCompanyBidNoticePreferenceCommand>()
        return GetCompanyBidNoticePreferenceCommand(1L, 1L)
    }

    private fun anyUpdateCommand(): UpdateCompanyBidNoticePreferenceCommand {
        any<UpdateCompanyBidNoticePreferenceCommand>()
        return UpdateCompanyBidNoticePreferenceCommand(1L, 1L, PreferredBidNoticeAmountRange.ANY)
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        const val COMPANY_ID = 77L
        const val TOKEN = "header.payload.signature"
        const val PATH = "/api/v1/companies/$COMPANY_ID/bid-notice-preferences"
        const val ANY_REQUEST = """{"preferredBidNoticeAmountRange":"ANY"}"""
        val PRINCIPAL = AccountPrincipal(ACCOUNT_ID, UUID.fromString("10000000-0000-0000-0000-000000000120"))
    }
}
