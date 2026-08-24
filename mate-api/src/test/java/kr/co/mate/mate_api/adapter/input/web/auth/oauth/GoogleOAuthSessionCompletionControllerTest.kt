package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import kr.co.mate.mate_api.adapter.input.web.auth.AuthenticationRequestOriginValidator
import kr.co.mate.mate_api.adapter.input.web.auth.RefreshTokenCookieWriter
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionCommand
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionUseCase
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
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

@WebMvcTest(GoogleOAuthSessionCompletionController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, AuthenticationCorsConfiguration::class, AuthenticationRequestOriginValidator::class)
@TestPropertySource(
    properties = [
        "mate.auth.http.frontend-origin=https://mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
        "mate.auth.http.refresh-origin-required=true",
    ],
)
class GoogleOAuthSessionCompletionControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: InitialBrowserSessionCompletionUseCase

    @MockitoBean
    private lateinit var completionCookies: OAuthSessionCompletionCookieWriter

    @MockitoBean
    private lateinit var refreshCookies: RefreshTokenCookieWriter

    @MockitoBean
    private lateinit var jwtProperties: JwtProperties

    @Test
    fun `valid completion promotes credential and clears only completion cookie`() {
        doReturn(RESULT).`when`(useCase).complete(anyCommand())
        doReturn(CLEAR_COMPLETION_COOKIE).`when`(completionCookies).clear()
        doReturn(REFRESH_COOKIE).`when`(refreshCookies).write(RESULT.refreshToken, RESULT.refreshExpiresAt)
        doReturn(Duration.ofMinutes(30)).`when`(jwtProperties).accessTokenValidity

        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
                    .cookie(
                        jakarta.servlet.http.Cookie(OAuthSessionCompletionCookieWriter.COOKIE_NAME, COMPLETION_TOKEN),
                        jakarta.servlet.http.Cookie(RefreshTokenCookieWriter.COOKIE_NAME, EXISTING_REFRESH_TOKEN),
                    ),
            ).andExpect(status().isOk)
            .andExpect { result ->
                assertThat(result.response.getHeaders(HttpHeaders.SET_COOKIE))
                    .hasSize(2)
                    .anySatisfy { value -> assertThat(value).startsWith("${OAuthSessionCompletionCookieWriter.COOKIE_NAME}=;") }
                    .anySatisfy { value ->
                        assertThat(value).startsWith("${RefreshTokenCookieWriter.COOKIE_NAME}=$COMPLETION_TOKEN")
                    }
            }.andExpect(jsonPath("$.data.accessToken").value(ACCESS_TOKEN))
            .andExpect(jsonPath("$.data.account.id").value(ACCOUNT_ID))
            .andExpect(content().string(not(containsString(COMPLETION_TOKEN))))
            .andExpect(content().string(not(containsString(EXISTING_REFRESH_TOKEN))))
    }

    @Test
    fun `invalid completion clears completion cookie without touching existing refresh cookie`() {
        doAnswer { throw MateException(AuthenticationErrorCode.SESSION_INVALID) }
            .`when`(useCase)
            .complete(anyCommand())
        doReturn(CLEAR_COMPLETION_COOKIE).`when`(completionCookies).clear()

        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
                    .cookie(
                        jakarta.servlet.http.Cookie(OAuthSessionCompletionCookieWriter.COOKIE_NAME, COMPLETION_TOKEN),
                        jakarta.servlet.http.Cookie(RefreshTokenCookieWriter.COOKIE_NAME, EXISTING_REFRESH_TOKEN),
                    ),
            ).andExpect(status().isUnauthorized)
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("${OAuthSessionCompletionCookieWriter.COOKIE_NAME}=;")))
            .andExpect(header().string(HttpHeaders.SET_COOKIE, not(containsString(RefreshTokenCookieWriter.COOKIE_NAME))))
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.SESSION_INVALID.code))

        verifyNoInteractions(refreshCookies)
    }

    @Test
    fun `invalid origin changes neither completion nor existing refresh cookie`() {
        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.ORIGIN, "https://evil.example")
                    .cookie(jakarta.servlet.http.Cookie(OAuthSessionCompletionCookieWriter.COOKIE_NAME, COMPLETION_TOKEN)),
            ).andExpect(status().isForbidden)
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN.code))

        verifyNoInteractions(useCase, completionCookies, refreshCookies)
    }

    private fun anyCommand(): InitialBrowserSessionCompletionCommand {
        org.mockito.ArgumentMatchers.any<InitialBrowserSessionCompletionCommand>()
        return InitialBrowserSessionCompletionCommand(null)
    }

    private companion object {
        const val PATH = "/api/v1/auth/oauth/google/session-completions"
        const val FRONTEND_ORIGIN = "https://mate.example"
        const val ACCOUNT_ID = 7L
        const val ACCESS_TOKEN = "signed.access.jwt"
        const val COMPLETION_TOKEN =
            "00000000-0000-0000-0000-000000000149.RRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRR"
        const val EXISTING_REFRESH_TOKEN =
            "00000000-0000-0000-0000-000000000148.EEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEE"
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val EXPIRES_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-31T03:00:00Z")
        val RESULT =
            LoginResult(
                ACCOUNT_ID,
                Email.of("user@example.com"),
                SESSION_ID,
                AuthenticationAccessToken(ACCESS_TOKEN, OffsetDateTime.parse("2026-08-24T03:30:00Z")),
                BrowserRefreshToken(SESSION_ID, COMPLETION_TOKEN),
                EXPIRES_AT,
                null,
            )
        val CLEAR_COMPLETION_COOKIE: ResponseCookie =
            ResponseCookie
                .from(OAuthSessionCompletionCookieWriter.COOKIE_NAME, "")
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path(PATH)
                .maxAge(0)
                .build()
        val REFRESH_COOKIE: ResponseCookie =
            ResponseCookie
                .from(RefreshTokenCookieWriter.COOKIE_NAME, COMPLETION_TOKEN)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path(RefreshTokenCookieWriter.COOKIE_PATH)
                .maxAge(604_800)
                .build()
    }
}
