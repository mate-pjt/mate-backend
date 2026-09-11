package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.postgres.notification.AccountNotificationRealtimeHealthIndicator
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.health.contributor.Status
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.concurrent.TimeUnit

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(TestcontainersConfiguration::class)
class LocalHealthEndpointIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var realtimeHealth: AccountNotificationRealtimeHealthIndicator

    @Test
    fun `local root liveness readiness and info are public with a healthy PostgreSQL`() {
        awaitRealtimeListenerReady()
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
        awaitRealtimeListenerReady()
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

    /**
     * 알림 수신기는 애플리케이션 시작 뒤 별도로 연결되므로 실제 수신 준비를 기다린 뒤 HTTP를 검사한다.
     * UP이면 검사를 이어가고, 안전 상한까지 준비되지 않으면 마지막 상태로 실패한다.
     * 상한은 성능 기준이 아닌 무한 대기 방지용이며 연결 주소나 예외 상세는 출력하지 않는다.
     */
    private fun awaitRealtimeListenerReady() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var listenerStatus = realtimeHealth.health().status
        while (listenerStatus != Status.UP && System.nanoTime() < deadline) {
            Thread.sleep(25)
            listenerStatus = realtimeHealth.health().status
        }
        assertThat(listenerStatus)
            .describedAs("실제 알림 수신기가 대기 상한 안에 PostgreSQL 수신 준비를 마쳐야 합니다")
            .isEqualTo(Status.UP)
    }
}
