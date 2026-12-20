package kr.co.mate.mate_api.adapter.input.web.testfixture

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.input.testfixture.StartTestFixtureSessionUseCase
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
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
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(TestFixtureSessionController::class)
@AutoConfigureMockMvc
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    UserApiSecurityConfiguration::class,
    TestFixtureSessionControllerTest.FixtureBeans::class,
)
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
class TestFixtureSessionControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var useCase: StartTestFixtureSessionUseCase

    @MockitoBean
    private lateinit var jwtProperties: JwtProperties

    @Test
    fun `로그인 없이 테스트 계정 키로 access token을 받고 refresh 쿠키는 받지 않는다`() {
        doReturn(RESULT).`when`(useCase).start("T1")
        doReturn(Duration.ofMinutes(30)).`when`(jwtProperties).accessTokenValidity

        mockMvc
            .perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("""{"accountKey":"T1"}"""))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
            .andExpect(jsonPath("$.data.accessToken").value("signed.access.jwt"))
            .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.data.expiresInSeconds").value(1800))
            .andExpect(jsonPath("$.data.account.email").value("t1@mate-test-fixture.invalid"))
    }

    @Test
    fun `목록에 없는 계정 키는 400을 준다`() {
        doThrow(MateException(GlobalErrorCode.INVALID_INPUT_VALUE)).`when`(useCase).start("admin")

        mockMvc
            .perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("""{"accountKey":"admin"}"""))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))
    }

    /** 테스트 계정 기능은 dev 프로필에서만 켜지므로 controller와 공개 경로 규칙을 직접 bean으로 등록해 프로필 조건을 건너뛴다. */
    @TestConfiguration
    class FixtureBeans {
        @Bean
        fun testFixtureSessionController(
            useCase: StartTestFixtureSessionUseCase,
            jwtProperties: JwtProperties,
        ) = TestFixtureSessionController(useCase, jwtProperties)

        @Bean
        fun testFixtureSessionAuthorizationConfigurer() = TestFixtureSessionAuthorizationConfigurer()
    }

    private companion object {
        const val PATH = "/api/v1/test-fixtures/sessions"
        val SESSION_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000071")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-12-20T03:00:00Z")
        val RESULT =
            LoginResult(
                9L,
                Email.of("t1@mate-test-fixture.invalid"),
                SESSION_ID,
                AuthenticationAccessToken("signed.access.jwt", NOW.plusMinutes(30)),
                BrowserRefreshToken(SESSION_ID, "$SESSION_ID.${"R".repeat(43)}"),
                NOW.plusDays(7),
                null,
            )
    }
}
