package kr.co.mate.mate_api.adapter.input.web.auth

import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.adapter.input.web.auth.request.LoginRequest
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationCompanyMembership
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.LoginCommand
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.input.auth.LoginUseCase
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseCookie
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(LoginController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, AuthenticationCorsConfiguration::class)
@TestPropertySource(
    properties = [
        "mate.auth.http.frontend-origin=https://mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
    ],
)
class LoginControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: LoginUseCase

    @MockitoBean
    private lateinit var cookieWriter: RefreshTokenCookieWriter

    @MockitoBean
    private lateinit var jwtProperties: JwtProperties

    @MockitoBean
    private lateinit var clientIpResolver: ClientIpResolver

    @BeforeEach
    fun setUpClientIpResolver() {
        doReturn(CLIENT_IP).`when`(clientIpResolver).resolve(anyServletRequest())
    }

    @Test
    fun `login returns 200 company context and refresh cookie without exposing refresh credential`() {
        var received: LoginCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RESULT
        }.`when`(useCase).login(anyLoginCommand())
        doReturn(Duration.ofMinutes(30)).`when`(jwtProperties).accessTokenValidity
        doReturn(COOKIE).`when`(cookieWriter).write(RESULT.refreshToken, RESULT.refreshExpiresAt)

        mockMvc
            .perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"email":"user@example.com","password":"Password1!"}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("mate_refresh_token=$REFRESH_TOKEN")))
            .andExpect(jsonPath("$.data.accessToken").value(ACCESS_TOKEN))
            .andExpect(jsonPath("$.data.account.id").value(123))
            .andExpect(jsonPath("$.data.account.email").value("user@example.com"))
            .andExpect(jsonPath("$.data.companyContext.companyId").value(77))
            .andExpect(jsonPath("$.data.companyContext.role").value("ADMIN"))
            .andExpect(jsonPath("$.data.companyOnboarding.status").value("COMPLETED"))
            .andExpect(jsonPath("$.data.companyOnboarding.availableActions[0]").value("EXPLORE"))
            .andExpect(content().string(not(containsString(REFRESH_TOKEN))))
        assertThat(received?.password?.value).isEqualTo("Password1!")
        assertThat(received?.clientIp).isEqualTo(CLIENT_IP)
        assertThat(received.toString()).doesNotContain("Password1!", "127.0.0.1")
    }

    @Test
    fun `missing null and wrong JSON field types return common 400 without invoking login`() {
        listOf(
            "{}",
            """{"email":null,"password":null}""",
            """{"email":[],"password":{}}""",
        ).forEach { body ->
            mockMvc
                .perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))
        }
        verifyNoInteractions(useCase)
    }

    @Test
    fun `invalid credentials response does not expose password or credential values`() {
        doAnswer { throw MateException(AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS) }
            .`when`(useCase)
            .login(anyLoginCommand())

        val body =
            mockMvc
                .perform(
                    post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""{"email":"user@example.com","password":"Wrong123!"}"""),
                ).andExpect(status().isUnauthorized)
                .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.INVALID_LOGIN_CREDENTIALS.code))
                .andReturn()
                .response
                .contentAsString

        assertThat(LoginRequest("user@example.com", "Wrong123!").toString()).doesNotContain("Wrong123!")
        assertThat(body).doesNotContain("Wrong123!", ACCESS_TOKEN, REFRESH_TOKEN, "refresh-digest")
    }

    @Test
    fun `login rate limit returns common 429 with retry after`() {
        doAnswer { throw MateException(AuthenticationErrorCode.LOGIN_RATE_LIMITED, 42) }
            .`when`(useCase)
            .login(anyLoginCommand())

        mockMvc
            .perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"email":"user@example.com","password":"Wrong123!"}"""),
            ).andExpect(status().isTooManyRequests)
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, "42"))
            .andExpect(jsonPath("$.retryAfterSeconds").value(42))
    }

    private fun anyLoginCommand(): LoginCommand {
        org.mockito.ArgumentMatchers.any<LoginCommand>()
        return LoginRequest("matcher@example.com", "Matcher1!").toCommand("127.0.0.1")
    }

    private fun anyServletRequest(): HttpServletRequest {
        org.mockito.ArgumentMatchers.any<HttpServletRequest>()
        return MockHttpServletRequest()
    }

    private companion object {
        const val CLIENT_IP = "203.0.113.10"
        const val ACCESS_TOKEN = "signed.access.jwt"
        const val REFRESH_TOKEN =
            "00000000-0000-0000-0000-000000000001.BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val REFRESH_EXPIRES_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-17T00:00:00Z")
        val RESULT =
            LoginResult(
                accountId = 123L,
                email = Email.of("user@example.com"),
                loginSessionId = SESSION_ID,
                accessToken = AuthenticationAccessToken(ACCESS_TOKEN, OffsetDateTime.parse("2026-08-10T00:30:00Z")),
                refreshToken = BrowserRefreshToken(SESSION_ID, REFRESH_TOKEN),
                refreshExpiresAt = REFRESH_EXPIRES_AT,
                companyMembership = AuthenticationCompanyMembership(77L, CompanyRole.ADMIN),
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
