package kr.co.mate.mate_api.adapter.input.web.auth

import kr.co.mate.mate_api.adapter.input.web.auth.RefreshTokenCookieWriter.Companion.COOKIE_NAME
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.LogoutCommand
import kr.co.mate.mate_api.application.port.input.auth.LogoutUseCase
import kr.co.mate.mate_api.application.port.input.auth.RefreshCommand
import kr.co.mate.mate_api.application.port.input.auth.RefreshResult
import kr.co.mate.mate_api.application.port.input.auth.RefreshUseCase
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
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

@WebMvcTest(BrowserSessionController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, AuthenticationCorsConfiguration::class, AuthenticationRequestOriginValidator::class)
@TestPropertySource(
    properties = [
        "mate.auth.http.frontend-origin=https://mate.example",
        "mate.auth.http.allowed-frontend-origins[0]=https://mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
        "mate.auth.http.refresh-origin-required=true",
    ],
)
class BrowserSessionControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var refreshUseCase: RefreshUseCase

    @MockitoBean
    private lateinit var logoutUseCase: LogoutUseCase

    @MockitoBean
    private lateinit var cookieWriter: RefreshTokenCookieWriter

    @MockitoBean
    private lateinit var jwtProperties: JwtProperties

    @Test
    fun `refresh returns authentication body and rotated cookie without exposing refresh token`() {
        doReturn(RESULT).`when`(refreshUseCase).refresh(anyRefreshCommand())
        doReturn(Duration.ofMinutes(30)).`when`(jwtProperties).accessTokenValidity
        doReturn(ROTATED_COOKIE).`when`(cookieWriter).write(RESULT.refreshToken, RESULT.refreshExpiresAt)

        mockMvc
            .perform(
                post("/api/v1/auth/token/refresh")
                    .header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
                    .cookie(jakarta.servlet.http.Cookie(COOKIE_NAME, ORIGINAL_REFRESH_TOKEN)),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString(ROTATED_REFRESH_TOKEN)))
            .andExpect(jsonPath("$.data.accessToken").value(ACCESS_TOKEN))
            .andExpect(jsonPath("$.data.account.id").value(ACCOUNT_ID))
            .andExpect(jsonPath("$.data.account.nickname").value("사용자"))
            .andExpect(content().string(not(containsString(ORIGINAL_REFRESH_TOKEN))))
            .andExpect(content().string(not(containsString(ROTATED_REFRESH_TOKEN))))
    }

    @ParameterizedTest
    @EnumSource(
        value = AuthenticationErrorCode::class,
        names = ["SESSION_INVALID", "SESSION_REPLACED", "AUTHENTICATION_ACCOUNT_NOT_ACTIVE"],
    )
    fun `refresh deletes cookie only for approved authentication errors`(errorCode: AuthenticationErrorCode) {
        doAnswer { throw MateException(errorCode) }
            .`when`(refreshUseCase)
            .refresh(anyRefreshCommand())
        doReturn(CLEAR_COOKIE).`when`(cookieWriter).clear()

        mockMvc
            .perform(post("/api/v1/auth/token/refresh").header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN))
            .andExpect(status().`is`(errorCode.httpStatus.value()))
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")))
            .andExpect(jsonPath("$.code").value(errorCode.code))
    }

    @Test
    fun `unexpected refresh failure does not change cookie or become authentication error`() {
        doAnswer { throw IllegalStateException("JWT issue failed") }
            .`when`(refreshUseCase)
            .refresh(anyRefreshCommand())

        mockMvc
            .perform(post("/api/v1/auth/token/refresh").header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN))
            .andExpect(status().isInternalServerError)
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))

        verifyNoInteractions(cookieWriter)
    }

    @Test
    fun `missing required origin changes neither database nor cookie`() {
        mockMvc
            .perform(post("/api/v1/auth/token/refresh"))
            .andExpect(status().isForbidden)
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN.code))

        verifyNoInteractions(refreshUseCase, logoutUseCase, cookieWriter)
    }

    @Test
    fun `different CORS origin returns common invalid origin without changing cookie`() {
        mockMvc
            .perform(post("/api/v1/auth/token/refresh").header(HttpHeaders.ORIGIN, "https://evil.example"))
            .andExpect(status().isForbidden)
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN.code))

        verifyNoInteractions(refreshUseCase, logoutUseCase, cookieWriter)
    }

    @Test
    fun `logout is idempotent and always clears request cookie after valid origin`() {
        doReturn(CLEAR_COOKIE).`when`(cookieWriter).clear()

        mockMvc
            .perform(post("/api/v1/auth/logout").header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")))
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data").doesNotExist())

        verify(logoutUseCase).logout(anyLogoutCommand())
        verify(refreshUseCase, never()).refresh(anyRefreshCommand())
    }

    private fun anyRefreshCommand(): RefreshCommand {
        org.mockito.ArgumentMatchers.any<RefreshCommand>()
        return RefreshCommand(null)
    }

    private fun anyLogoutCommand(): LogoutCommand {
        org.mockito.ArgumentMatchers.any<LogoutCommand>()
        return LogoutCommand(null)
    }

    private companion object {
        const val ACCOUNT_ID = 123L
        const val FRONTEND_ORIGIN = "https://mate.example"
        const val ACCESS_TOKEN = "signed.access.jwt"
        const val ORIGINAL_REFRESH_TOKEN =
            "00000000-0000-0000-0000-000000000001.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        const val ROTATED_REFRESH_TOKEN =
            "00000000-0000-0000-0000-000000000001.BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val REFRESH_EXPIRES_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-17T00:00:00Z")
        val RESULT =
            RefreshResult(
                accountId = ACCOUNT_ID,
                email = Email.of("user@example.com"),
                loginSessionId = SESSION_ID,
                accessToken = AuthenticationAccessToken(ACCESS_TOKEN, OffsetDateTime.parse("2026-08-10T00:30:00Z")),
                refreshToken = BrowserRefreshToken(SESSION_ID, ROTATED_REFRESH_TOKEN),
                refreshExpiresAt = REFRESH_EXPIRES_AT,
                companyMembership = null,
                nickname = "사용자",
            )
        val ROTATED_COOKIE: ResponseCookie =
            ResponseCookie
                .from(COOKIE_NAME, ROTATED_REFRESH_TOKEN)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(604_000)
                .build()
        val CLEAR_COOKIE: ResponseCookie =
            ResponseCookie
                .from(COOKIE_NAME, "")
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(0)
                .build()
    }
}
