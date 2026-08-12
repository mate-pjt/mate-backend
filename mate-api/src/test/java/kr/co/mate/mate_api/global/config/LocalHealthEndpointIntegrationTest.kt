package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(TestcontainersConfiguration::class)
class LocalHealthEndpointIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `local root liveness readiness and info are public with a healthy PostgreSQL`() {
        listOf(
            "/actuator/health",
            "/actuator/health/liveness",
            "/actuator/health/readiness",
        ).forEach { path ->
            mockMvc
                .perform(get(path))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("UP"))
        }

        mockMvc
            .perform(get("/actuator/info"))
            .andExpect(status().isOk)
    }

    @Test
    fun `public health JSON hides contributors details locations and exceptions`() {
        listOf(
            "/actuator/health",
            "/actuator/health/liveness",
            "/actuator/health/readiness",
        ).forEach { path ->
            val body =
                mockMvc
                    .perform(get(path))
                    .andExpect(status().isOk)
                    .andExpect(jsonPath("$.status").value("UP"))
                    .andExpect(jsonPath("$.components").doesNotExist())
                    .andExpect(jsonPath("$.details").doesNotExist())
                    .andReturn()
                    .response
                    .contentAsString

            assertThat(body)
                .doesNotContain("jdbc:")
                .doesNotContain("localhost:1025")
                .doesNotContain("exception")
                .doesNotContain("stackTrace")
        }
    }

    @Test
    fun `local mail health is rejected when no nonblank internal token is configured`() {
        mockMvc
            .perform(get("/actuator/health/mail"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("C004"))
    }

    @WithMockUser
    @Test
    fun `authenticated callers cannot traverse into hidden root or readiness components`() {
        listOf(
            "/actuator/health/db",
            "/actuator/health/readiness/db",
        ).forEach { path ->
            mockMvc
                .perform(get(path))
                .andExpect(status().isNotFound)
        }
    }
}
