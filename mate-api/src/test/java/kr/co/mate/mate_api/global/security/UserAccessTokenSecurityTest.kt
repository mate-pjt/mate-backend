package kr.co.mate.mate_api.global.security

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@WebMvcTest(UserAccessTokenTestController::class)
@AutoConfigureMockMvc
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    UserApiSecurityConfiguration::class,
    UserAccessTokenTestAuthorizationConfiguration::class,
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
class UserAccessTokenSecurityTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: AccessAuthenticationUseCase

    @Test
    fun `browser can preflight Authorization header for a protected user API`() {
        mockMvc
            .perform(
                options("/api/v1/test/protected")
                    .header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, HttpMethod.GET.name())
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, HttpHeaders.AUTHORIZATION),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, org.hamcrest.Matchers.containsString("GET")))
            .andExpect(
                header().string(
                    HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS,
                    org.hamcrest.Matchers.containsString(HttpHeaders.AUTHORIZATION),
                ),
            ).andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))

        verifyNoInteractions(useCase)
    }

    @Test
    fun `user filter path boundary excludes exact and nested auth admin internal paths only`() {
        val filter = UserAccessTokenFilter(useCase, mock(SecurityErrorResponseWriter::class.java))
        val excluded =
            listOf(
                "/internal",
                "/internal/jobs",
                "/api/v1/admin",
                "/api/v1/admin/jobs",
                "/api/v1/auth",
                "/api/v1/auth/token/refresh",
            )

        excluded.forEach { path ->
            assertThat(filter.shouldNotFilter(MockHttpServletRequest("GET", path))).isTrue()
        }
        assertThat(filter.shouldNotFilter(MockHttpServletRequest("GET", "/api/v1/authentication"))).isFalse()
        assertThat(filter.shouldNotFilter(MockHttpServletRequest("GET", "/api/v1/bids"))).isFalse()
        assertThat(filter.shouldNotFilter(MockHttpServletRequest("GET", "/actuator/health"))).isTrue()
    }

    @Test
    fun `public API passes without authorization while protected API uses common access token 401`() {
        mockMvc
            .perform(get("/api/v1/test/public"))
            .andExpect(status().isOk)
            .andExpect(content().string("public"))
        mockMvc
            .perform(get("/api/v1/test/protected"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("ACCESS_TOKEN_INVALID"))

        verifyNoInteractions(useCase)
    }

    @Test
    fun `OAuth social signup refresh and logout public boundary is exact by HTTP method`() {
        listOf(
            get("/api/v1/auth/oauth/google/authorizations"),
            get("/api/v1/auth/oauth/google/callback"),
            get("/api/v1/auth/social-signups/current"),
            post("/api/v1/auth/social-signups"),
            post("/api/v1/auth/token/refresh"),
            post("/api/v1/auth/logout"),
        ).forEach { request -> mockMvc.perform(request).andExpect(status().isNotFound) }

        listOf(
            post("/api/v1/auth/oauth/google/authorizations"),
            post("/api/v1/auth/oauth/google/callback"),
            post("/api/v1/auth/social-signups/current"),
            get("/api/v1/auth/social-signups"),
            get("/api/v1/auth/token/refresh"),
            get("/api/v1/auth/logout"),
        ).forEach { request -> mockMvc.perform(request).andExpect(status().isUnauthorized) }

        verifyNoInteractions(useCase)
    }

    @Test
    fun `WebSocket handshake GET is public while other methods remain protected`() {
        mockMvc
            .perform(get("/ws/v1/notifications"))
            .andExpect(status().isNotFound)
        mockMvc
            .perform(post("/ws/v1/notifications"))
            .andExpect(status().isUnauthorized)

        verifyNoInteractions(useCase)
    }

    @Test
    fun `case insensitive Bearer token authenticates only the minimal principal`() {
        doAnswer { invocation ->
            val command = invocation.getArgument<AccessAuthenticationCommand>(0)
            assertThat(command.accessToken).isEqualTo(ACCESS_TOKEN)
            assertThat(command.toString()).doesNotContain(ACCESS_TOKEN)
            PRINCIPAL
        }.`when`(useCase).authenticate(anyAccessCommand())

        mockMvc
            .perform(get("/api/v1/test/protected").header(HttpHeaders.AUTHORIZATION, "bEaReR $ACCESS_TOKEN"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.accountId").value(42))
            .andExpect(jsonPath("$.loginSessionId").value(SESSION_ID.toString()))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(ACCESS_TOKEN))))
    }

    @Test
    fun `empty duplicate comma joined or other authorization scheme is rejected before use case`() {
        val malformedRequests =
            listOf(
                get("/api/v1/test/protected").header(HttpHeaders.AUTHORIZATION, "Bearer "),
                get("/api/v1/test/protected").header(HttpHeaders.AUTHORIZATION, "Basic credential"),
                get("/api/v1/test/protected").header(HttpHeaders.AUTHORIZATION, "Bearer first,Bearer second"),
                get("/api/v1/test/protected").header(HttpHeaders.AUTHORIZATION, "Bearer first", "Bearer second"),
            )

        malformedRequests.forEach { request ->
            mockMvc
                .perform(request)
                .andExpect(status().isUnauthorized)
                .andExpect(jsonPath("$.code").value("ACCESS_TOKEN_INVALID"))
        }
        verifyNoInteractions(useCase)
    }

    @Test
    fun `expected token session and account errors preserve their external status and code`() {
        val errors =
            listOf(
                AuthenticationErrorCode.ACCESS_TOKEN_INVALID,
                AuthenticationErrorCode.SESSION_REPLACED,
                AuthenticationErrorCode.SESSION_INVALID,
                AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE,
            )
        errors.forEach { error ->
            doThrow(MateException(error)).`when`(useCase).authenticate(anyAccessCommand())
            mockMvc
                .perform(get("/api/v1/test/protected").header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
                .andExpect(status().`is`(error.httpStatus.value()))
                .andExpect(jsonPath("$.code").value(error.code))
        }
    }

    @Test
    fun `unexpected application failure is not converted to access token 401`() {
        doThrow(MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR))
            .`when`(useCase)
            .authenticate(anyAccessCommand())

        val assertion =
            assertThatThrownBy {
                mockMvc.perform(get("/api/v1/test/protected").header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            }
        assertion.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    fun `unknown auth path is protected while internal and admin paths bypass the user JWT use case`() {
        mockMvc
            .perform(get("/api/v1/auth/test").header(HttpHeaders.AUTHORIZATION, "not-a-user-bearer"))
            .andExpect(status().isUnauthorized)
        mockMvc
            .perform(get("/internal/test").header(HttpHeaders.AUTHORIZATION, "Bearer operations-token"))
            .andExpect(status().isOk)
        mockMvc
            .perform(get("/api/v1/admin/test").header(HttpHeaders.AUTHORIZATION, "Bearer operations-token"))
            .andExpect(status().isOk)

        verifyNoInteractions(useCase)
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private companion object {
        const val FRONTEND_ORIGIN = "https://app.mate.example"
        const val ACCESS_TOKEN = "header.payload.signature"
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000042")
        val PRINCIPAL = AccountPrincipal(42L, SESSION_ID)
    }
}

@RestController
class UserAccessTokenTestController {
    @GetMapping("/api/v1/test/public")
    fun publicApi(): String = "public"

    @GetMapping("/api/v1/test/protected")
    fun protectedApi(): Map<String, Any> {
        val authentication = requireNotNull(SecurityContextHolder.getContext().authentication)
        val principal = authentication.principal as AccountPrincipal
        return mapOf("accountId" to principal.accountId, "loginSessionId" to principal.loginSessionId)
    }

    @GetMapping("/api/v1/auth/test")
    fun authApi(): String = "auth"

    @GetMapping("/internal/test")
    fun internalApi(): String = "internal"

    @GetMapping("/api/v1/admin/test")
    fun adminApi(): String = "admin"
}

@TestConfiguration
class UserAccessTokenTestAuthorizationConfiguration {
    @Bean
    fun publicUserApiAuthorizationConfigurer(): DomainAuthorizationConfigurer =
        object : DomainAuthorizationConfigurer {
            override fun configureAuthorization(
                auth: AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry,
            ) {
                auth.requestMatchers("/api/v1/test/public").permitAll()
            }
        }
}
