package kr.co.mate.mate_api.adapter.input.web.auth.socialsignup

import kr.co.mate.mate_api.adapter.input.web.auth.RefreshTokenCookieWriter
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.GetCurrentSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.RequiredAgreementResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupCurrentResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.slf4j.MDC
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

class SocialSignupControllerTest {
    private val currentUseCase = mock(GetCurrentSocialSignupUseCase::class.java)
    private val completeUseCase = mock(CompleteSocialSignupUseCase::class.java)
    private val signupCookies = mock(SocialSignupCookieWriter::class.java)
    private val refreshCookies = mock(RefreshTokenCookieWriter::class.java)
    private val jwtProperties = mock(JwtProperties::class.java)
    private val controller = SocialSignupController(currentUseCase, completeUseCase, signupCookies, refreshCookies, jwtProperties)

    @Test
    fun `current response uses exact Web fields without ticket`() {
        `when`(currentUseCase.getCurrent("ticket")).thenReturn(
            SocialSignupCurrentResult(
                Email.of("verified@example.com"),
                "가입자",
                null,
                NOW.plusMinutes(15),
                listOf(RequiredAgreementResult(AgreementCode.TERMS_OF_SERVICE, "v1", "서비스 이용약관")),
            ),
        )

        val response = controller.current("ticket").body?.data!!

        assertThat(response.verifiedEmail).isEqualTo("verified@example.com")
        assertThat(response.requiredAgreements.single().code).isEqualTo(AgreementCode.TERMS_OF_SERVICE)
        assertThat(response.javaClass.declaredFields.map { it.name })
            .containsExactlyInAnyOrder("verifiedEmail", "suggestedName", "profileImageUrl", "expiresAt", "requiredAgreements")
    }

    @Test
    fun `completion clears signup cookie and writes refresh cookie`() {
        `when`(jwtProperties.accessTokenValidity).thenReturn(Duration.ofMinutes(30))
        `when`(completeUseCase.complete(anyCompleteCommand())).thenReturn(RESULT)
        `when`(signupCookies.clear()).thenReturn(CLEAR_SIGNUP)
        MDC.put("traceId", "trace-social-signup")
        `when`(refreshCookies.write(RESULT.refreshToken, RESULT.refreshExpiresAt)).thenReturn(REFRESH_COOKIE)

        val response =
            controller.complete(
                "ticket",
                CompleteSocialSignupRequest(
                    "가입자",
                    null,
                    null,
                    listOf(AgreementAcceptanceRequest(AgreementCode.TERMS_OF_SERVICE, "v1")),
                ),
            )

        assertThat(response.statusCode.value()).isEqualTo(201)
        assertThat(response.headers[HttpHeaders.SET_COOKIE])
            .containsExactly(CLEAR_SIGNUP.toString(), REFRESH_COOKIE.toString())
        assertThat(
            response.body
                ?.data
                ?.companyOnboarding
                ?.availableActions
                ?.map { it.name },
        ).containsExactly("START_NOW", "FIND_COMPANY", "REGISTER_COMPANY")
    }

    private fun anyCompleteCommand(): CompleteSocialSignupCommand {
        any<CompleteSocialSignupCommand>()
        return CompleteSocialSignupCommand(null, "fallback", null, null, emptyList())
    }

    @Test
    fun `terminal handler clears invalid ticket cookie with stable code`() {
        `when`(signupCookies.clear()).thenReturn(CLEAR_SIGNUP)

        `when`(currentUseCase.getCurrent("expired")).thenThrow(
            SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_SIGNUP_EXPIRED),
        )

        val response = controller.current("expired")

        assertThat(response.statusCode.value()).isEqualTo(410)
        assertThat(response.headers.getFirst(HttpHeaders.SET_COOKIE)).isEqualTo(CLEAR_SIGNUP.toString())
        assertThat(response.body?.code).isEqualTo("SOCIAL_SIGNUP_EXPIRED")
        assertThat(response.body?.traceId).isEqualTo("trace-social-signup")
        MDC.clear()
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        const val REFRESH_VALUE = "00000000-0000-0000-0000-000000000149.RRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRR"
        val RESULT =
            SignupResult(
                1L,
                Email.of("verified@example.com"),
                SESSION_ID,
                AuthenticationAccessToken("access", NOW.plusMinutes(30)),
                BrowserRefreshToken(SESSION_ID, REFRESH_VALUE),
                NOW.plusDays(7),
            )
        val CLEAR_SIGNUP: ResponseCookie =
            ResponseCookie
                .from("mate_social_signup", "")
                .httpOnly(true)
                .path("/api/v1/auth/social-signups")
                .maxAge(0)
                .build()
        val REFRESH_COOKIE: ResponseCookie =
            ResponseCookie
                .from("mate_refresh_token", REFRESH_VALUE)
                .httpOnly(true)
                .path("/api/v1/auth")
                .build()
    }
}
