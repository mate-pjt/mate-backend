package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import jakarta.servlet.http.Cookie
import kr.co.mate.mate_api.adapter.input.web.auth.AuthenticationRequestOriginValidator
import kr.co.mate.mate_api.adapter.input.web.auth.RefreshTokenCookieWriter
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionCommand
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionUseCase
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mockingDetails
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(GoogleOAuthSessionCompletionController::class, NaverOAuthSessionCompletionController::class)
@AutoConfigureMockMvc
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    AuthenticationRequestOriginValidator::class,
    OAuthAttemptCookieReader::class,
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
class GoogleOAuthSessionCompletionControllerTest {
    @Autowired private lateinit var mockMvc: MockMvc

    @MockitoBean private lateinit var useCase: InitialBrowserSessionCompletionUseCase

    @MockitoBean private lateinit var attemptCookieWriter: OAuthAttemptCookieWriter

    @MockitoBean private lateinit var refreshCookies: RefreshTokenCookieWriter

    @MockitoBean private lateinit var jwtProperties: JwtProperties

    @Test
    fun `completion selects exact attempt and returns access plus refresh while clearing only its cookie`() {
        doReturn(RESULT).`when`(useCase).complete(anyCommand())
        doReturn(
            ResponseCookie
                .from(COOKIE_NAME, "")
                .path(OAuthAttemptCookieWriter.COOKIE_PATH)
                .maxAge(0)
                .build(),
        ).`when`(attemptCookieWriter)
            .clear(FLOW_ID)
        doReturn(
            ResponseCookie
                .from(RefreshTokenCookieWriter.COOKIE_NAME, REFRESH)
                .httpOnly(true)
                .secure(true)
                .build(),
        ).`when`(refreshCookies)
            .write(RESULT.refreshToken, RESULT.refreshExpiresAt)
        doReturn(Duration.ofMinutes(30)).`when`(jwtProperties).accessTokenValidity

        mockMvc
            .perform(
                post(PATH)
                    .param("flowId", FLOW_ID.toString())
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(Cookie(COOKIE_NAME, BINDING), Cookie(OTHER_COOKIE, "C".repeat(43))),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.accessToken").value("signed.access.jwt"))
            .andExpect(content().string(not(containsString(REFRESH))))
            .andExpect(content().string(not(containsString(BINDING))))
            .andExpect { result ->
                assertThat(result.response.getHeaders(HttpHeaders.SET_COOKIE))
                    .hasSize(2)
                    .anySatisfy { assertThat(it).startsWith("$COOKIE_NAME=;").contains("Max-Age=0") }
                    .anySatisfy { assertThat(it).startsWith("${RefreshTokenCookieWriter.COOKIE_NAME}=$REFRESH") }
                    .noneSatisfy { assertThat(it).contains(OTHER_COOKIE) }
            }
        val command =
            mockingDetails(useCase)
                .invocations
                .single { it.method.name == "complete" }
                .getArgument<InitialBrowserSessionCompletionCommand>(0)
        assertThat(command.flowId).isEqualTo(FLOW_ID)
        assertThat(command.browserBinding).isEqualTo(BINDING)
        assertThat(command.requestOrigin).isEqualTo(ORIGIN)
    }

    @Test
    fun `naver completion path passes the NAVER provider and clears only its attempt cookie`() {
        doReturn(RESULT).`when`(useCase).complete(anyCommand())
        doReturn(
            ResponseCookie
                .from(COOKIE_NAME, "")
                .path(OAuthAttemptCookieWriter.COOKIE_PATH)
                .maxAge(0)
                .build(),
        ).`when`(attemptCookieWriter)
            .clear(FLOW_ID)
        doReturn(ResponseCookie.from(RefreshTokenCookieWriter.COOKIE_NAME, REFRESH).build())
            .`when`(refreshCookies)
            .write(RESULT.refreshToken, RESULT.refreshExpiresAt)
        doReturn(Duration.ofMinutes(30)).`when`(jwtProperties).accessTokenValidity

        mockMvc
            .perform(
                post(NAVER_PATH)
                    .param("flowId", FLOW_ID.toString())
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(Cookie(COOKIE_NAME, BINDING)),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.accessToken").value("signed.access.jwt"))
        val command =
            mockingDetails(useCase)
                .invocations
                .single { it.method.name == "complete" }
                .getArgument<InitialBrowserSessionCompletionCommand>(0)
        assertThat(command.provider).isEqualTo(SocialAuthProvider.NAVER)
        assertThat(command.flowId).isEqualTo(FLOW_ID)
    }

    @Test
    fun `invalid consumed or mismatched attempt changes no cookies`() {
        doAnswer { throw MateException(AuthenticationErrorCode.SESSION_INVALID) }.`when`(useCase).complete(anyCommand())
        mockMvc
            .perform(
                post(PATH)
                    .param("flowId", FLOW_ID.toString())
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(Cookie(COOKIE_NAME, BINDING)),
            ).andExpect(status().isUnauthorized)
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.SESSION_INVALID.code))
        verifyNoInteractions(attemptCookieWriter, refreshCookies)
    }

    @Test
    fun `missing Origin is rejected even when refresh allows its omission`() {
        mockMvc
            .perform(post(PATH).param("flowId", FLOW_ID.toString()).cookie(Cookie(COOKIE_NAME, BINDING)))
            .andExpect(status().isForbidden)
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(useCase, attemptCookieWriter, refreshCookies)
    }

    @Test
    fun `disallowed and duplicate Origin never reaches completion`() {
        listOf(arrayOf("https://evil.example"), arrayOf(ORIGIN, ORIGIN), arrayOf("null")).forEach { origins ->
            mockMvc
                .perform(
                    post(
                        PATH,
                    ).param("flowId", FLOW_ID.toString()).header(HttpHeaders.ORIGIN, *origins).cookie(Cookie(COOKIE_NAME, BINDING)),
                ).andExpect(status().isForbidden)
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        }
        verifyNoInteractions(useCase, attemptCookieWriter, refreshCookies)
    }

    @Test
    fun `missing malformed and duplicate flowId are rejected`() {
        listOf(emptyArray(), arrayOf("bad-id"), arrayOf("1-1-1-1-1"), arrayOf(FLOW_ID.toString(), FLOW_ID.toString())).forEach { ids ->
            val request = post(PATH).header(HttpHeaders.ORIGIN, ORIGIN).cookie(Cookie(COOKIE_NAME, BINDING))
            if (ids.isNotEmpty()) request.param("flowId", *ids)
            mockMvc.perform(request).andExpect(status().isBadRequest).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        }
        verifyNoInteractions(useCase, attemptCookieWriter, refreshCookies)
    }

    @Test
    fun `another attempt cookie cannot substitute for requested flow`() {
        mockMvc
            .perform(
                post(PATH).param("flowId", FLOW_ID.toString()).header(HttpHeaders.ORIGIN, ORIGIN).cookie(Cookie(OTHER_COOKIE, BINDING)),
            ).andExpect(status().isUnauthorized)
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(useCase, attemptCookieWriter, refreshCookies)
    }

    @Test
    fun `duplicate selected cookie is rejected without changing cookies`() {
        mockMvc
            .perform(
                post(PATH)
                    .param("flowId", FLOW_ID.toString())
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(Cookie(COOKIE_NAME, BINDING), Cookie(COOKIE_NAME, "C".repeat(43))),
            ).andExpect(status().isBadRequest)
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(useCase, attemptCookieWriter, refreshCookies)
    }

    @Test
    @DisplayName("대문자 flowId는 동일 UUID로 파싱되더라도 거절한다")
    fun complete_uppercaseFlowId_rejectsBeforeUseCase() {
        val lowercase = "abcdefab-cdef-abcd-efab-cdefabcdefab"
        mockMvc
            .perform(
                post(PATH)
                    .param("flowId", lowercase.uppercase())
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(Cookie("${OAuthAttemptCookieWriter.COOKIE_NAME_PREFIX}$lowercase", BINDING)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.OAUTH_REQUEST_INVALID.code))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(useCase, attemptCookieWriter, refreshCookies)
    }

    @ParameterizedTest
    @ValueSource(strings = [ORIGIN, OTHER_ORIGIN])
    @DisplayName("각 허용 프론트의 완료 POST preflight는 credentials와 정확한 Origin을 허용한다")
    fun preflight_allowedFrontend_allowsCredentialedPost(origin: String) {
        mockMvc
            .perform(
                options(PATH)
                    .header(HttpHeaders.ORIGIN, origin)
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, HttpHeaders.CONTENT_TYPE),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, containsString("POST")))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsString(HttpHeaders.CONTENT_TYPE)))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(useCase, attemptCookieWriter, refreshCookies)
    }

    @Test
    @DisplayName("미허용 프론트의 preflight에는 credentials를 허용하지 않는다")
    fun preflight_unlistedFrontend_rejectsBeforeUseCase() {
        mockMvc
            .perform(
                options(PATH)
                    .header(HttpHeaders.ORIGIN, "https://evil.example")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"),
            ).andExpect(status().isForbidden)
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verifyNoInteractions(useCase, attemptCookieWriter, refreshCookies)
    }

    @ParameterizedTest
    @ValueSource(strings = [ORIGIN, OTHER_ORIGIN])
    @DisplayName("각 허용 프론트는 실제 완료 응답의 access와 쿠키를 credentials CORS로 받는다")
    fun complete_allowedFrontend_returnsCredentialedCorsResponse(origin: String) {
        doReturn(RESULT).`when`(useCase).complete(anyCommand())
        doReturn(ResponseCookie.from(COOKIE_NAME, "").maxAge(0).build()).`when`(attemptCookieWriter).clear(FLOW_ID)
        doReturn(ResponseCookie.from(RefreshTokenCookieWriter.COOKIE_NAME, REFRESH).build())
            .`when`(refreshCookies)
            .write(RESULT.refreshToken, RESULT.refreshExpiresAt)
        doReturn(Duration.ofMinutes(30)).`when`(jwtProperties).accessTokenValidity

        mockMvc
            .perform(post(PATH).param("flowId", FLOW_ID.toString()).header(HttpHeaders.ORIGIN, origin).cookie(Cookie(COOKIE_NAME, BINDING)))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
            .andExpect(jsonPath("$.data.accessToken").value("signed.access.jwt"))
            .andExpect { assertThat(it.response.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(2) }
        val command =
            mockingDetails(useCase)
                .invocations
                .single { it.method.name == "complete" }
                .getArgument<InitialBrowserSessionCompletionCommand>(0)
        assertThat(command.requestOrigin).isEqualTo(origin)
    }

    private fun anyCommand(): InitialBrowserSessionCompletionCommand {
        org.mockito.ArgumentMatchers.any<InitialBrowserSessionCompletionCommand>()
        return InitialBrowserSessionCompletionCommand(FLOW_ID, BINDING, ORIGIN)
    }

    private companion object {
        const val PATH = "/api/v1/auth/oauth/google/session-completions"
        const val NAVER_PATH = "/api/v1/auth/oauth/naver/session-completions"
        const val ORIGIN = "https://mate.example"
        const val OTHER_ORIGIN = "https://local.mate.example:3000"
        val FLOW_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000234")
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val COOKIE_NAME = "${OAuthAttemptCookieWriter.COOKIE_NAME_PREFIX}$FLOW_ID"
        val OTHER_COOKIE = "${OAuthAttemptCookieWriter.COOKIE_NAME_PREFIX}00000000-0000-0000-0000-000000000235"
        val BINDING = "B".repeat(43)
        val REFRESH = "$SESSION_ID.${"R".repeat(43)}"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        val RESULT =
            LoginResult(
                7L,
                Email.of("user@example.com"),
                SESSION_ID,
                AuthenticationAccessToken("signed.access.jwt", NOW.plusMinutes(30)),
                BrowserRefreshToken(SESSION_ID, REFRESH),
                NOW.plusDays(7),
                null,
            )
    }
}
