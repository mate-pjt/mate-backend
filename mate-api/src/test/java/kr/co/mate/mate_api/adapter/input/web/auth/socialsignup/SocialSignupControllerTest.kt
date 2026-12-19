package kr.co.mate.mate_api.adapter.input.web.auth.socialsignup

import jakarta.servlet.http.Cookie
import kr.co.mate.mate_api.adapter.input.web.auth.AuthenticationRequestOriginValidator
import kr.co.mate.mate_api.adapter.input.web.auth.RefreshTokenCookieWriter
import kr.co.mate.mate_api.adapter.input.web.auth.oauth.OAuthAttemptCookieReader
import kr.co.mate.mate_api.adapter.input.web.auth.oauth.OAuthAttemptCookieWriter
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.GetCurrentSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.RequiredAgreementResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupAttemptCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupCurrentResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(SocialSignupController::class)
@Import(
    kr.co.mate.mate_api.global.config.TimeConfig::class,
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    AuthenticationRequestOriginValidator::class,
    OAuthAttemptCookieReader::class,
    OAuthAttemptCookieWriter::class,
    RefreshTokenCookieWriter::class,
)
@TestPropertySource(
    properties = [
        "mate.auth.http.frontend-origin=https://mate.example",
        "mate.auth.http.allowed-frontend-origins[0]=https://mate.example",
        "mate.auth.http.allowed-frontend-origins[1]=https://local.mate.example:3000",
        "mate.auth.http.refresh-cookie-secure=true",
        "mate.auth.http.refresh-origin-required=false",
    ],
)
class SocialSignupControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var current: GetCurrentSocialSignupUseCase

    @MockitoBean private lateinit var complete: CompleteSocialSignupUseCase

    @MockitoBean private lateinit var jwt: JwtProperties

    @Test
    fun `current selects exact attempt from two cookies without exposing credentials`() {
        doReturn(
            SocialSignupCurrentResult(
                Email.of("verified@example.com"),
                "가입자",
                null,
                NOW.plusMinutes(15),
                listOf(
                    RequiredAgreementResult(AgreementCode.TERMS_OF_SERVICE, "v1", "서비스 이용약관", "첫 줄\n<b>둘째 줄</b>"),
                    RequiredAgreementResult(AgreementCode.PRIVACY_POLICY, "v1", "개인정보 처리방침"),
                ),
            ),
        ).`when`(current)
            .getCurrent(anyAttempt())
        val response =
            mvc
                .perform(
                    get("$PATH/current")
                        .param("flowId", FLOW_ID.toString())
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .cookie(Cookie(COOKIE, BINDING), Cookie(OTHER_COOKIE, OTHER_BINDING)),
                ).andExpect(status().isOk)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.data.verifiedEmail").value("verified@example.com"))
                .andExpect(jsonPath("$.data.requiredAgreements[0].content").value("첫 줄\n<b>둘째 줄</b>"))
                .andExpect(jsonPath("$.data.requiredAgreements[1].content").hasJsonPath())
                .andExpect(jsonPath("$.data.requiredAgreements[1].content").doesNotExist())
                .andReturn()
                .response
        assertThat(response.contentAsString).doesNotContain(BINDING, OTHER_BINDING)
        val input = mockingDetails(current).invocations.single { it.method.name == "getCurrent" }.getArgument<SocialSignupAttemptCommand>(0)
        assertThat(input.flowId).isEqualTo(FLOW_ID)
        assertThat(input.browserBinding).isEqualTo(BINDING)
        assertThat(input.requestOrigin).isEqualTo(ORIGIN)
    }

    @Test
    fun `completion clears only selected cookie and returns access JSON plus refresh`() {
        doReturn(Duration.ofMinutes(30)).`when`(jwt).accessTokenValidity
        doReturn(RESULT).`when`(complete).complete(anyComplete())
        val response =
            mvc
                .perform(
                    post(PATH)
                        .param("flowId", FLOW_ID.toString())
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .cookie(Cookie(COOKIE, BINDING), Cookie(OTHER_COOKIE, OTHER_BINDING))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY),
                ).andExpect(status().isCreated)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.accessToken").value("signed.access.jwt"))
                .andReturn()
                .response
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
            .hasSize(2)
            .anySatisfy { assertThat(it).startsWith("$COOKIE=;").contains("Path=/api/v1/auth;", "Max-Age=0") }
            .anySatisfy { assertThat(it).startsWith("mate_refresh_token=") }
            .noneSatisfy { assertThat(it).contains(OTHER_COOKIE) }
        assertThat(response.contentAsString).doesNotContain(BINDING, REFRESH)
        val input = mockingDetails(complete).invocations.single { it.method.name == "complete" }.getArgument<CompleteSocialSignupCommand>(0)
        assertThat(input.attempt.flowId).isEqualTo(FLOW_ID)
        assertThat(input.attempt.browserBinding).isEqualTo(BINDING)
        assertThat(input.attempt.requestOrigin).isEqualTo(ORIGIN)
        assertThat(input.name).isEqualTo("가입자")
    }

    @Test
    fun `another attempt cookie cannot substitute missing selected cookie`() {
        mvc
            .perform(
                get("$PATH/current")
                    .param("flowId", FLOW_ID.toString())
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(Cookie(OTHER_COOKIE, OTHER_BINDING)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("SOCIAL_SIGNUP_INVALID"))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(current, complete)
    }

    @Test
    fun `terminal signup errors preserve unrelated and unverified attempt cookies`() {
        doThrow(SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_SIGNUP_EXPIRED)).`when`(current).getCurrent(anyAttempt())
        mvc
            .perform(
                get("$PATH/current")
                    .param("flowId", FLOW_ID.toString())
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(Cookie(COOKIE, BINDING)),
            ).andExpect(status().isGone)
            .andExpect(jsonPath("$.code").value("SOCIAL_SIGNUP_EXPIRED"))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
    }

    @Test
    fun `missing or duplicate flowId is rejected before use case`() {
        for (values in listOf(emptyList(), listOf(FLOW_ID.toString(), OTHER_ID.toString()), listOf("1-1-1-1-1"))) {
            val request = get("$PATH/current").header(HttpHeaders.ORIGIN, ORIGIN).cookie(Cookie(COOKIE, BINDING))
            if (values.isNotEmpty()) request.param("flowId", *values.toTypedArray())
            mvc.perform(request).andExpect(status().isBadRequest)
        }
        verifyNoInteractions(current)
    }

    @Test
    fun `signup requires Origin even when refresh configuration makes it optional`() {
        mvc
            .perform(get("$PATH/current").param("flowId", FLOW_ID.toString()).cookie(Cookie(COOKIE, BINDING)))
            .andExpect(status().isForbidden)
        mvc
            .perform(
                post(PATH)
                    .param("flowId", FLOW_ID.toString())
                    .cookie(Cookie(COOKIE, BINDING))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(BODY),
            ).andExpect(status().isForbidden)
        verifyNoInteractions(current, complete)
    }

    @ParameterizedTest
    @ValueSource(strings = ["missing", "duplicate", "malformed", "uppercase"])
    @DisplayName("가입 완료 POST의 flowId는 누락·중복·축약·대문자를 거절한다")
    fun complete_noncanonicalFlowId_rejectsBeforeUseCase(input: String) {
        val request =
            request("POST")
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(Cookie(COOKIE, BINDING))
        when (input) {
            "duplicate" -> request.queryParam("flowId", FLOW_ID.toString(), FLOW_ID.toString())
            "malformed" -> request.queryParam("flowId", "1-1-1-1-1")
            "uppercase" -> request.queryParam("flowId", "ABCDEFAB-CDEF-ABCD-EFAB-CDEFABCDEFAB")
        }
        mvc
            .perform(request)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.OAUTH_REQUEST_INVALID.code))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(current, complete)
    }

    @Test
    @DisplayName("가입 조회도 같은 UUID의 대문자 표기를 허용하지 않는다")
    fun current_uppercaseFlowId_rejectsBeforeUseCase() {
        mvc
            .perform(
                request("GET")
                    .queryParam("flowId", "ABCDEFAB-CDEF-ABCD-EFAB-CDEFABCDEFAB")
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(Cookie(COOKIE, BINDING)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.OAUTH_REQUEST_INVALID.code))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(current, complete)
    }

    @ParameterizedTest
    @ValueSource(strings = ["GET", "POST"])
    @DisplayName("가입 조회와 완료의 중복 Origin은 서비스 호출 전에 거절한다")
    fun signup_duplicateOrigin_rejectsBeforeUseCase(method: String) {
        mvc
            .perform(
                request(method)
                    .queryParam("flowId", FLOW_ID.toString())
                    .header(HttpHeaders.ORIGIN, ORIGIN, ORIGIN)
                    .cookie(Cookie(COOKIE, BINDING)),
            ).andExpect(status().isForbidden)
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(current, complete)
    }

    @ParameterizedTest
    @CsvSource(
        "GET,https://mate.example",
        "GET,https://local.mate.example:3000",
        "POST,https://mate.example",
        "POST,https://local.mate.example:3000",
    )
    @DisplayName("각 허용 프론트의 가입 조회와 완료는 credentials CORS 응답을 받는다")
    fun signup_allowedOrigin_returnsCredentialedCorsResponse(
        method: String,
        origin: String,
    ) {
        doReturn(SocialSignupCurrentResult(Email.of("verified@example.com"), "가입자", null, NOW.plusMinutes(15), emptyList()))
            .`when`(current)
            .getCurrent(anyAttempt())
        doReturn(RESULT).`when`(complete).complete(anyComplete())
        doReturn(Duration.ofMinutes(30)).`when`(jwt).accessTokenValidity
        val response =
            mvc
                .perform(
                    request(method)
                        .queryParam("flowId", FLOW_ID.toString())
                        .header(HttpHeaders.ORIGIN, origin)
                        .cookie(Cookie(COOKIE, BINDING)),
                ).andExpect(status().`is`(if (method == "GET") 200 else 201))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        if (method == "GET") {
            response.andExpect(jsonPath("$.data.verifiedEmail").value("verified@example.com"))
            response.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
            val input = mockingDetails(current).invocations.single().getArgument<SocialSignupAttemptCommand>(0)
            assertThat(input.requestOrigin).isEqualTo(origin)
        } else {
            response.andExpect(jsonPath("$.data.accessToken").value("signed.access.jwt"))
            response.andExpect { assertThat(it.response.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(2) }
            val input = mockingDetails(complete).invocations.single().getArgument<CompleteSocialSignupCommand>(0)
            assertThat(input.attempt.requestOrigin).isEqualTo(origin)
        }
    }

    @ParameterizedTest
    @ValueSource(strings = [ORIGIN, "https://local.mate.example:3000"])
    @DisplayName("각 허용 프론트의 JSON 가입 완료 preflight는 credentials를 허용한다")
    fun preflight_allowedOrigin_allowsSignupCompletion(origin: String) {
        mvc
            .perform(
                options(PATH)
                    .header(HttpHeaders.ORIGIN, origin)
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, HttpHeaders.CONTENT_TYPE),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, org.hamcrest.Matchers.containsString("POST")))
            .andExpect(
                header().string(
                    HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS,
                    org.hamcrest.Matchers.containsString(HttpHeaders.CONTENT_TYPE),
                ),
            ).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(current, complete)
    }

    @ParameterizedTest
    @ValueSource(strings = ["GET", "POST"])
    @DisplayName("이전 고정 가입 쿠키는 새 시도의 쿠키를 대신할 수 없다")
    fun signup_legacyCookieOnly_rejectsWithoutCookieChanges(method: String) {
        mvc
            .perform(
                request(method)
                    .queryParam("flowId", FLOW_ID.toString())
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(Cookie("mate_social_signup", BINDING)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID.code))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(current, complete)
    }

    @ParameterizedTest
    @ValueSource(strings = ["GET", "POST"])
    @DisplayName("동일 시도의 중복 쿠키는 가입 조회와 완료에서 모두 거절한다")
    fun signup_duplicateAttemptCookie_rejectsBeforeUseCase(method: String) {
        mvc
            .perform(
                request(method)
                    .queryParam("flowId", FLOW_ID.toString())
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(Cookie(COOKIE, BINDING), Cookie(COOKIE, OTHER_BINDING)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.OAUTH_REQUEST_INVALID.code))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(current, complete)
    }

    @Test
    @DisplayName("가입 완료 서비스가 만료를 알리면 실패 응답은 어느 쿠키도 지우지 않는다")
    fun complete_expiredAttempt_preservesAllCookies() {
        doThrow(SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_SIGNUP_EXPIRED)).`when`(complete).complete(anyComplete())
        mvc
            .perform(
                request("POST")
                    .queryParam("flowId", FLOW_ID.toString())
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(Cookie(COOKIE, BINDING), Cookie(OTHER_COOKIE, OTHER_BINDING)),
            ).andExpect(status().isGone)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.SOCIAL_SIGNUP_EXPIRED.code))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
    }

    private fun request(method: String): MockHttpServletRequestBuilder =
        if (method == "GET") get("$PATH/current") else post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)

    private fun anyAttempt(): SocialSignupAttemptCommand {
        any<SocialSignupAttemptCommand>()
        return SocialSignupAttemptCommand(FLOW_ID, BINDING, ORIGIN)
    }

    private fun anyComplete(): CompleteSocialSignupCommand {
        any<CompleteSocialSignupCommand>()
        return CompleteSocialSignupCommand(SocialSignupAttemptCommand(FLOW_ID, BINDING, ORIGIN), "fallback", null, null, emptyList())
    }

    private companion object {
        const val PATH = "/api/v1/auth/social-signups"
        const val ORIGIN = "https://mate.example"
        val NOW: OffsetDateTime = OffsetDateTime.now()
        val FLOW_ID: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val OTHER_ID: UUID = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val COOKIE = "mate_oauth_attempt_$FLOW_ID"
        val OTHER_COOKIE = "mate_oauth_attempt_$OTHER_ID"
        val BINDING = "A".repeat(43)
        val OTHER_BINDING = "B".repeat(43)
        val REFRESH = "$FLOW_ID.${"R".repeat(43)}"
        const val BODY = """{
            "name":"가입자","birthDate":null,"mobilePhone":null,
            "agreementAcceptances":[{"code":"TERMS_OF_SERVICE","version":"v1"}]
        }"""
        val RESULT =
            SignupResult(
                1L,
                Email.of("verified@example.com"),
                FLOW_ID,
                AuthenticationAccessToken("signed.access.jwt", NOW.plusMinutes(30)),
                BrowserRefreshToken(FLOW_ID, REFRESH),
                NOW.plusDays(7),
            )
    }
}
