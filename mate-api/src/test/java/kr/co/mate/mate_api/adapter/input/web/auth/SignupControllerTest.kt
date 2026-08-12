package kr.co.mate.mate_api.adapter.input.web.auth

import kr.co.mate.mate_api.adapter.input.web.auth.request.SignupRequest
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.SignupCommand
import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.application.port.input.auth.SignupUseCase
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.http.ResponseCookie
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(SignupController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, AuthenticationCorsConfiguration::class)
@TestPropertySource(
    properties = [
        "mate.auth.http.frontend-origin=https://mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
    ],
)
class SignupControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: SignupUseCase

    @MockitoBean
    private lateinit var cookieWriter: RefreshTokenCookieWriter

    @MockitoBean
    private lateinit var jwtProperties: JwtProperties

    @Test
    fun `signup returns final auth response and refresh cookie without exposing refresh credential in JSON`() {
        var received: SignupCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RESULT
        }.`when`(useCase).signup(anySignupCommand())
        doReturn(Duration.ofMinutes(30)).`when`(jwtProperties).accessTokenValidity
        doReturn(COOKIE).`when`(cookieWriter).write(RESULT.refreshToken, RESULT.refreshExpiresAt)

        mockMvc
            .perform(
                post("/api/v1/auth/signup")
                    .header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"signupToken":"$SIGNUP_TOKEN","password":"Password1!"}"""),
            ).andExpect(status().isCreated)
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("mate_refresh_token=$REFRESH_TOKEN")))
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Path=/api/v1/auth")))
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Secure")))
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Lax")))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.RETRY_AFTER))
            .andExpect(jsonPath("$.data.accessToken").value(ACCESS_TOKEN))
            .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.data.expiresInSeconds").value(1800))
            .andExpect(jsonPath("$.data.account.id").value(123))
            .andExpect(jsonPath("$.data.account.email").value("user@example.com"))
            .andExpect(jsonPath("$.data.companyContext").value(nullValue()))
            .andExpect(jsonPath("$.data.companyOnboarding.status").value("NOT_STARTED"))
            .andExpect(jsonPath("$.data.companyOnboarding.availableActions[0]").value("REGISTER_COMPANY"))
            .andExpect(jsonPath("$.data.companyOnboarding.availableActions[1]").value("EXPLORE"))
            .andExpect(content().string(not(containsString(REFRESH_TOKEN))))
        assertThat(received?.signupToken).isEqualTo(SIGNUP_TOKEN)
        assertThat(received?.password).isEqualTo("Password1!")
    }

    @Test
    fun `credential CORS allows only exact frontend origin POST OPTIONS and Content-Type`() {
        mockMvc
            .perform(
                options("/api/v1/auth/signup")
                    .header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, HttpMethod.POST.name())
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, HttpHeaders.CONTENT_TYPE),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, containsString("POST")))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, HttpHeaders.CONTENT_TYPE))

        mockMvc
            .perform(
                options("/api/v1/auth/signup")
                    .header(HttpHeaders.ORIGIN, "https://attacker.example")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, HttpMethod.POST.name())
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, HttpHeaders.CONTENT_TYPE),
            ).andExpect(status().isForbidden)
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
    }

    @Test
    fun `request and error response do not expose signup token password or digest`() {
        doAnswer { throw MateException(AuthenticationErrorCode.SIGNUP_GRANT_INVALID) }
            .`when`(useCase)
            .signup(anySignupCommand())

        val response =
            mockMvc
                .perform(
                    post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""{"signupToken":"$SIGNUP_TOKEN","password":"Password1!"}"""),
                ).andExpect(status().isBadRequest)
                .andReturn()
                .response
                .contentAsString

        assertThat(SignupRequest(SIGNUP_TOKEN, "Password1!").toString())
            .doesNotContain(SIGNUP_TOKEN, "Password1!")
        assertThat(response).doesNotContain(SIGNUP_TOKEN, "Password1!", "refresh-digest")
    }

    @Test
    fun `missing null and wrong JSON field types return the common 400 response`() {
        listOf(
            "{}",
            """{"signupToken":null,"password":null}""",
            """{"signupToken":[],"password":{}}""",
        ).forEach { body ->
            mockMvc
                .perform(
                    post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))
                .andExpect(jsonPath("$.message").isNotEmpty)
        }
        verifyNoInteractions(useCase)
    }

    @Test
    fun `empty signup token and password return the common 400 response`() {
        doAnswer { throw MateException(AuthenticationErrorCode.SIGNUP_GRANT_INVALID) }
            .`when`(useCase)
            .signup(anySignupCommand())

        mockMvc
            .perform(
                post("/api/v1/auth/signup")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"signupToken":"","password":""}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.SIGNUP_GRANT_INVALID.code))
            .andExpect(jsonPath("$.message").isNotEmpty)
    }

    private fun anySignupCommand(): SignupCommand {
        org.mockito.ArgumentMatchers.any<SignupCommand>()
        return SignupCommand("A".repeat(43), "Matcher1!")
    }

    private companion object {
        const val FRONTEND_ORIGIN = "https://mate.example"
        const val SIGNUP_TOKEN = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        const val ACCESS_TOKEN = "signed.access.jwt"
        const val REFRESH_TOKEN =
            "00000000-0000-0000-0000-000000000001.BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val REFRESH_EXPIRES_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-17T00:00:00Z")
        val RESULT =
            SignupResult(
                accountId = 123L,
                email = Email.of("user@example.com"),
                loginSessionId = SESSION_ID,
                accessToken = AuthenticationAccessToken(ACCESS_TOKEN, OffsetDateTime.parse("2026-08-10T00:30:00Z")),
                refreshToken = BrowserRefreshToken(SESSION_ID, REFRESH_TOKEN),
                refreshExpiresAt = REFRESH_EXPIRES_AT,
            )
        val COOKIE: ResponseCookie =
            ResponseCookie
                .from("mate_refresh_token", REFRESH_TOKEN)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(604_000)
                .build()
    }
}
