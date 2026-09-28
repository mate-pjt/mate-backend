package kr.co.mate.mate_api.adapter.input.postgres.notification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.health.contributor.Status
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.TimeUnit

@SpringBootTest(webEnvironment = RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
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
class AccountNotificationRealtimeAvailabilityTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var listener: PostgresAccountNotificationChangeListener

    @Autowired
    private lateinit var health: AccountNotificationRealtimeHealthIndicator

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @Test
    fun `degraded listener is excluded from readiness and exact REST count remains available`() {
        jdbc.execute("TRUNCATE TABLE account_notifications, accounts RESTART IDENTITY CASCADE")
        val accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES ('realtime-availability@example.com','ACTIVE') RETURNING id",
                    Long::class.java,
                ),
            )
        doAnswer { AccountPrincipal(accountId, UUID.randomUUID()) }
            .`when`(authentication)
            .authenticate(anyAccessCommand())
        listener.stop()
        health.retrying()

        try {
            assertThat(health.health().status.code).isEqualTo("DEGRADED")
            val rootHealth = get("/actuator/health")
            assertThat(rootHealth.statusCode()).isEqualTo(200)
            assertThat(rootHealth.body()).contains("\"status\":\"DEGRADED\"")
            assertThat(rootHealth.body()).doesNotContain("components", "details", "accountNotificationRealtime")

            val readiness = get("/actuator/health/readiness")
            assertThat(readiness.statusCode()).isEqualTo(200)
            assertThat(readiness.body()).contains("\"status\":\"UP\"")

            val unreadCount = get("/api/v1/me/notifications/unread-count", "Bearer access-token")
            assertThat(unreadCount.statusCode()).isEqualTo(200)
            assertThat(unreadCount.headers().firstValue(HttpHeaders.CACHE_CONTROL)).hasValue("no-store")
            assertThat(unreadCount.body()).contains("\"unreadCount\":0")
        } finally {
            listener.start()
            assertThat(awaitCondition { health.health().status == Status.UP }).isTrue()
        }
    }

    private fun get(
        path: String,
        authorization: String? = null,
    ): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port$path")).GET()
        authorization?.let { request.header(HttpHeaders.AUTHORIZATION, it) }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun awaitCondition(condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(25)
        }
        return condition()
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }
}
