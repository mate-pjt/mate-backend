package kr.co.mate.mate_api.adapter.out.airflow

import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.RuntimeFeatureErrorCode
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
                    enabled = true,
                    baseUrl = server.url("/").toString().removeSuffix("/"),
                    manualDagId = "manual-base-amount",
                    purchaseItemManualDagId = "manual-purchase-item",
                    authToken = "airflow-token",
                    connectTimeout = Duration.ofSeconds(1),
                    readTimeout = Duration.ofSeconds(1),
                    retryDelay = 0,
                ),
            )

        @Bean
        fun purchaseItemClient(): AirflowPurchaseItemManualCollectionClient =
            AirflowPurchaseItemManualCollectionClient(
                AirflowProperties(
                    enabled = true,
                    baseUrl = server.url("/").toString().removeSuffix("/"),
                    manualDagId = "manual-base-amount",
                    purchaseItemManualDagId = "manual-purchase-item",
                    authToken = "airflow-token",
                    connectTimeout = Duration.ofSeconds(1),
                    readTimeout = Duration.ofSeconds(1),
                    retryDelay = 0,
                ),
            )
    }

    @Autowired
    private lateinit var client: AirflowManualCollectionClient

    @Autowired
    private lateinit var purchaseItemClient: AirflowPurchaseItemManualCollectionClient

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

    @DisplayName("구매품목 수동 요청은 전용 DAG ID와 deterministic run ID로 제출한다")
    @Test
    fun purchaseItemTrigger_success_sendsDedicatedContract() {
        server.enqueue(MockResponse().setResponseCode(200))

        purchaseItemClient.trigger(61L, 3L)

        val request = server.takeRequest()
        assertThat(request.path).isEqualTo("/api/v2/dags/manual-purchase-item/dagRuns")
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer airflow-token")
        assertThat(request.body.readUtf8())
            .contains("\"dag_run_id\":\"mate-purchase-item-manual-61-g3\"")
            .contains("\"requestId\":61")
            .contains("\"triggerGeneration\":3")
    }

    @DisplayName("구매품목 DAG run의 409 응답은 재제출 멱등 성공이다")
    @Test
    fun purchaseItemTrigger_conflict_isIdempotentSuccess() {
        server.enqueue(MockResponse().setResponseCode(409))

        assertThatCode { purchaseItemClient.trigger(62L, 4L) }.doesNotThrowAnyException()

        assertThat(requestsMade()).isEqualTo(1)
    }

    @DisplayName("구매품목 429와 5xx는 각각 세 번 재시도한 뒤 일시 장애로 분류한다")
    @Test
    fun purchaseItemTrigger_temporaryFailures_retryThreeTimes() {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(429)) }

        assertThatThrownBy { purchaseItemClient.trigger(63L, 1L) }
            .isInstanceOf(AirflowTemporarilyUnavailableException::class.java)
        assertThat(requestsMade()).isEqualTo(3)

        requestCountBefore = server.requestCount
        repeat(3) { server.enqueue(MockResponse().setResponseCode(503)) }

        assertThatThrownBy { purchaseItemClient.trigger(64L, 1L) }
            .isInstanceOf(AirflowTemporarilyUnavailableException::class.java)
        assertThat(requestsMade()).isEqualTo(3)
    }

    @DisplayName("구매품목 대표 4xx는 재시도하지 않고 영구 거부로 분류한다")
    @Test
    fun purchaseItemTrigger_nonRetryable4xx_rejectsOnce() {
        server.enqueue(MockResponse().setResponseCode(400))

        assertThatThrownBy { purchaseItemClient.trigger(65L, 1L) }
            .isInstanceOf(AirflowTriggerRejectedException::class.java)
        assertThat(requestsMade()).isEqualTo(1)
    }

    @DisplayName("구매품목 Airflow 연결 실패는 일시 장애로 분류한다")
    @Test
    fun purchaseItemTrigger_connectionFailure_isTemporary() {
        val unavailable =
            AirflowPurchaseItemManualCollectionClient(
                AirflowProperties(
                    enabled = true,
                    baseUrl = "http://127.0.0.1:1",
                    manualDagId = "manual-base-amount",
                    purchaseItemManualDagId = "manual-purchase-item",
                    authToken = "synthetic-token",
                    connectTimeout = Duration.ofMillis(100),
                    readTimeout = Duration.ofMillis(100),
                    retryDelay = 0,
                ),
            )

        assertThatThrownBy { unavailable.trigger(66L, 1L) }
            .isInstanceOf(AirflowTemporarilyUnavailableException::class.java)
    }

    private fun requestsMade(): Int = server.requestCount - requestCountBefore

    @Test
    fun trigger_disabledWithoutCredentials_rejectsWithoutHttp() {
        val properties = disabledProperties()
        val disabled = AirflowManualCollectionClient(properties)
        assertThatThrownBy { disabled.trigger(1L) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED)
            }
        assertThat(requestsMade()).isZero()
    }

    @Test
    fun purchaseItemTrigger_disabledWithoutCredentials_rejectsWithoutHttp() {
        val properties = disabledProperties()
        val disabled = AirflowPurchaseItemManualCollectionClient(properties)
        assertThatThrownBy { disabled.trigger(1L, 1L) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED)
            }
        assertThat(requestsMade()).isZero()
    }

    private fun disabledProperties() =
        AirflowProperties(
            enabled = false,
            baseUrl = server.url("/").toString(),
            authToken = "",
            manualDagId = "manual-base-amount",
            purchaseItemManualDagId = "manual-purchase-item",
            connectTimeout = Duration.ofSeconds(1),
            readTimeout = Duration.ofSeconds(1),
            retryDelay = 0,
        )

    companion object {
        private val server = MockWebServer().apply { start() }

        @JvmStatic
        @AfterAll
        fun shutdown() {
            server.shutdown()
        }
    }
}
