package kr.co.mate.mate_api.adapter.out.airflow

import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.retry.annotation.EnableRetry
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.SpringExtension
import java.time.Duration
import java.util.concurrent.TimeUnit

@ExtendWith(SpringExtension::class)
@ContextConfiguration(classes = [AirflowManualCollectionClientTest.TestConfig::class])
@TestPropertySource(properties = ["mate.api.airflow.retry-delay=0"])
class AirflowManualCollectionClientTest {
    @Configuration
    @EnableRetry(proxyTargetClass = true)
    class TestConfig {
        @Bean
        fun client(): AirflowManualCollectionClient =
            AirflowManualCollectionClient(
                AirflowProperties(
                    baseUrl = server.url("/").toString().removeSuffix("/"),
                    manualDagId = "manual-base-amount",
                    authToken = "airflow-token",
                    connectTimeout = Duration.ofSeconds(1),
                    readTimeout = Duration.ofSeconds(1),
                    retryDelay = 0,
                ),
            )
    }

    @Autowired
    private lateinit var client: AirflowManualCollectionClient

    private var requestCountBefore = 0

    @BeforeEach
    fun recordRequestCount() {
        while (server.takeRequest(1, TimeUnit.MILLISECONDS) != null) {
            // 이전 테스트의 기록을 비워 각 요청 본문을 독립적으로 검증한다.
        }
        requestCountBefore = server.requestCount
    }

    @DisplayName("수동 요청은 Airflow v2 계약에 맞춰 제출한다")
    @Test
    fun trigger_success_sendsStableContract() {
        server.enqueue(MockResponse().setResponseCode(200))

        client.trigger(41L)

        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/api/v2/dags/manual-base-amount/dagRuns")
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer airflow-token")
        assertThat(request.body.readUtf8())
            .contains("\"dag_run_id\":\"mate-base-amount-manual-41\"")
            .contains("\"logical_date\":null")
            .contains("\"manualRequestId\":41")
    }

    @DisplayName("이미 존재하는 DAG run 응답 409는 멱등 성공으로 취급한다")
    @Test
    fun trigger_conflict_isIdempotentSuccess() {
        server.enqueue(MockResponse().setResponseCode(409))

        assertThatCode { client.trigger(42L) }.doesNotThrowAnyException()

        assertThat(requestsMade()).isEqualTo(1)
    }

    @DisplayName("429와 5xx는 최대 세 번 재시도한 뒤 일시 장애로 전파한다")
    @Test
    fun trigger_temporaryFailures_retriesThreeTimes() {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(429)) }

        assertThatThrownBy { client.trigger(43L) }
            .isInstanceOf(AirflowTemporarilyUnavailableException::class.java)
        assertThat(requestsMade()).isEqualTo(3)

        requestCountBefore = server.requestCount
        repeat(3) { server.enqueue(MockResponse().setResponseCode(503)) }

        assertThatThrownBy { client.trigger(44L) }
            .isInstanceOf(AirflowTemporarilyUnavailableException::class.java)
        assertThat(requestsMade()).isEqualTo(3)
    }

    @DisplayName("재시도 대상이 아닌 4xx는 한 번만 호출하고 영구 거부로 분류한다")
    @Test
    fun trigger_nonRetryableClientError_rejectsImmediately() {
        server.enqueue(MockResponse().setResponseCode(400))

        assertThatThrownBy { client.trigger(45L) }
            .isInstanceOf(AirflowTriggerRejectedException::class.java)
        assertThat(requestsMade()).isEqualTo(1)
    }

    private fun requestsMade(): Int = server.requestCount - requestCountBefore

    companion object {
        private val server = MockWebServer().apply { start() }

        @JvmStatic
        @AfterAll
        fun shutdown() {
            server.shutdown()
        }
    }
}
