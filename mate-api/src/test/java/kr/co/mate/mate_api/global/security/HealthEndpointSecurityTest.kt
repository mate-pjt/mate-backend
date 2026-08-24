package kr.co.mate.mate_api.global.security

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@WebMvcTest(HealthSecurityTestController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, UserApiSecurityConfiguration::class, HealthSecurityTestConfiguration::class)
@TestPropertySource(properties = ["mate.internal-api.ingestion-token=operations-token", "mate.internal-api.token-required=true"])
class HealthEndpointRequiredTokenSecurityTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `only exact liveness readiness root health and info paths are public`() {
        PUBLIC_PATHS.forEach { path ->
            mockMvc.perform(get(path)).andExpect(status().isOk).andExpect(content().string("public-health"))
        }
        NESTED_PATHS.forEach { path ->
            mockMvc.perform(get(path)).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("ACCESS_TOKEN_INVALID"))
        }
    }

    @Test
    fun `internal and admin paths require the configured internal token`() {
        listOf("/internal/test", "/api/v1/admin/test").forEach { path ->
            mockMvc.perform(get(path)).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("C004"))
            mockMvc
                .perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer operations-token"))
                .andExpect(status().isOk)
                .andExpect(content().string("ROLE_INTERNAL_API"))
        }
    }

    @Test
    fun `SMTP health requires the configured internal token`() {
        mockMvc.perform(get(INTERNAL_MAIL_HEALTH_PATH)).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("C004"))
        mockMvc
            .perform(get(INTERNAL_MAIL_HEALTH_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer operations-token"))
            .andExpect(status().isOk)
            .andExpect(content().string("ROLE_INTERNAL_API"))
    }

    private companion object {
        val PUBLIC_PATHS = listOf("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness", "/actuator/info")
        val NESTED_PATHS =
            listOf(
                "/actuator/health/component",
                "/actuator/health/liveness/component",
                "/actuator/health/readiness/component",
                "/actuator/health/mail/component",
                "/actuator/info/component",
            )
    }
}

@WebMvcTest(HealthSecurityTestController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, UserApiSecurityConfiguration::class, HealthSecurityTestConfiguration::class)
@TestPropertySource(properties = ["mate.internal-api.ingestion-token=", "mate.internal-api.token-required=false"])
class HealthEndpointOptionalTokenSecurityTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `blank optional token grants only internal and admin paths`() {
        listOf("/internal/test", "/api/v1/admin/test").forEach { path ->
            mockMvc.perform(get(path)).andExpect(status().isOk).andExpect(content().string("ROLE_INTERNAL_API"))
        }
        mockMvc.perform(get("/actuator/health/mail")).andExpect(status().isUnauthorized)
    }
}

@RestController
class HealthSecurityTestController {
    @GetMapping("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness", "/actuator/info")
    fun publicHealth(): String = "public-health"

    @GetMapping("/internal/test", "/api/v1/admin/test")
    fun internalApi(): String =
        requireNotNull(requireNotNull(SecurityContextHolder.getContext().authentication).authorities.single().authority)

    @GetMapping(INTERNAL_MAIL_HEALTH_PATH)
    fun mailHealth(): String =
        requireNotNull(requireNotNull(SecurityContextHolder.getContext().authentication).authorities.single().authority)

    @GetMapping(
        "/actuator/health/component",
        "/actuator/health/liveness/component",
        "/actuator/health/readiness/component",
        "/actuator/health/mail/component",
        "/actuator/info/component",
    )
    fun nestedHealth(): String = "nested-health"
}

@TestConfiguration
class HealthSecurityTestConfiguration {
    @Bean
    fun accessAuthenticationUseCase(): AccessAuthenticationUseCase = mock(AccessAuthenticationUseCase::class.java)
}
