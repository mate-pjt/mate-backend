package kr.co.mate.mate_api.adapter.out.airflow

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchWork
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchOutcome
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
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.retry.annotation.EnableRetry
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.SpringExtension
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@ExtendWith(SpringExtension::class)
@ContextConfiguration(classes = [AirflowManualCollectionClientTest.TestConfig::class])
@TestPropertySource(properties = ["mate.api.airflow.retry-delay=0"])
class AirflowManualCollectionClientTest {
    @Configuration
    @EnableRetry(proxyTargetClass = true)
    class TestConfig {
        @Bean
        fun tokens(): AirflowAccessTokenProvider =
            AirflowAccessTokenProvider(
                { CompletableFuture.completedFuture(AirflowIssuedToken("airflow-token", Instant.MAX)) },
                Clock.systemUTC(),
            )

        @Bean
        fun client(): AirflowManualCollectionClient =
            AirflowManualCollectionClient(
                AirflowProperties(
                    enabled = true,
                    baseUrl = server.url("/").toString().removeSuffix("/"),
                    manualDagId = "manual-base-amount",
                    purchaseItemManualDagId = "manual-purchase-item",
                    username = "synthetic-user",
                    password = "synthetic-password",
                    connectTimeout = Duration.ofSeconds(1),
                    readTimeout = Duration.ofSeconds(1),
                    retryDelay = 0,
                ),
                tokens(),
            )

        @Bean
        fun purchaseItemClient(): AirflowPurchaseItemManualCollectionClient =
            AirflowPurchaseItemManualCollectionClient(
                AirflowProperties(
                    enabled = true,
                    baseUrl = server.url("/").toString().removeSuffix("/"),
                    manualDagId = "manual-base-amount",
                    purchaseItemManualDagId = "manual-purchase-item",
                    username = "synthetic-user",
                    password = "synthetic-password",
                    connectTimeout = Duration.ofSeconds(1),
                    readTimeout = Duration.ofSeconds(1),
                    retryDelay = 0,
                ),
                tokens(),
            )
    }

    @Autowired
    private lateinit var client: AirflowManualCollectionClient

    @Autowired
    private lateinit var tokens: AirflowAccessTokenProvider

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
                    username = "synthetic-user",
                    password = "synthetic-password",
                    connectTimeout = Duration.ofMillis(100),
                    readTimeout = Duration.ofMillis(100),
                    retryDelay = 0,
                ),
                tokens,
            )

        assertThatThrownBy { unavailable.trigger(66L, 1L) }
            .isInstanceOf(AirflowTemporarilyUnavailableException::class.java)
    }

    private fun requestsMade(): Int = server.requestCount - requestCountBefore

    @Test
    fun `three clients share lazy real token issuance`() {
        AirflowAuthFixture().use { fixture ->
            assertThat(fixture.server.requestCount).isZero()
            val token = fixture.enqueueToken()
            fixture.server.enqueue(MockResponse().setResponseCode(200))
            fixture.server.enqueue(MockResponse().setResponseCode(409))
            fixture.server.enqueue(MockResponse().setBody(fixture.rangeBody))
            fixture.manual.trigger(1)
            fixture.purchase.trigger(2, 3)
            assertThat(fixture.range.execute(fixture.work)).isEqualTo(NaraRangeDispatchOutcome.MATCHED)
            assertThat(fixture.server.takeRequest().path).isEqualTo("/auth/token")
            repeat(3) { assertThat(fixture.server.takeRequest().getHeader("Authorization")).isEqualTo("Bearer $token") }
            assertThat(fixture.server.requestCount).isEqualTo(4)
        }
    }

    @Test
    fun `both manual clients recover one 401 with exact same idempotent body`() {
        listOf(false, true).forEach { purchase ->
            AirflowAuthFixture().use { fixture ->
                val first = fixture.enqueueToken()
                fixture.server.enqueue(MockResponse().setResponseCode(401).setBody("SECRET_SENTINEL"))
                val second = fixture.enqueueToken()
                fixture.server.enqueue(MockResponse().setResponseCode(200))
                if (purchase) fixture.purchase.trigger(21, 4) else fixture.manual.trigger(21)
                assertThat(fixture.server.takeRequest().path).isEqualTo("/auth/token")
                val original = fixture.server.takeRequest()
                assertThat(fixture.server.takeRequest().path).isEqualTo("/auth/token")
                val retry = fixture.server.takeRequest()
                assertThat(retry.path).isEqualTo(original.path)
                assertThat(retry.method).isEqualTo(original.method)
                assertThat(retry.body.readUtf8()).isEqualTo(original.body.readUtf8())
                assertThat(original.getHeader("Authorization")).isEqualTo("Bearer $first")
                assertThat(retry.getHeader("Authorization")).isEqualTo("Bearer $second")
                assertThat(fixture.server.requestCount).isEqualTo(4)
            }
        }
    }

    @Test
    fun `second 401 rejects and suppresses future login without exposing response or exception chain`() {
        AirflowAuthFixture().use { fixture ->
            repeat(2) {
                fixture.enqueueToken()
                fixture.server.enqueue(MockResponse().setResponseCode(401).setBody("SECRET_SENTINEL"))
            }
            val error = assertThrows<AirflowTriggerRejectedException> { fixture.manual.trigger(1) }
            assertThat(error.statusCode).isEqualTo(401)
            assertThat(error.stackTraceToString()).doesNotContain("SECRET_SENTINEL", "synthetic-password", fixture.properties.baseUrl)
            assertThat(error.suppressed).isEmpty()
            assertThat(error.cause?.cause).isNull()
            assertThrows<AirflowTriggerRejectedException> { fixture.purchase.trigger(2, 1) }
            assertThat(fixture.server.requestCount).isEqualTo(4)
        }
    }

    @Test
    fun `403 and redirect reject without replacing token or following location`() {
        listOf(403, 307).forEach { status ->
            AirflowAuthFixture().use { fixture ->
                val token = fixture.enqueueToken()
                fixture.server.enqueue(MockResponse().setResponseCode(status).setHeader("Location", fixture.server.url("/stolen")))
                fixture.server.enqueue(MockResponse().setResponseCode(200))
                assertThat(assertThrows<AirflowTriggerRejectedException> { fixture.manual.trigger(1) }.statusCode).isEqualTo(status)
                fixture.purchase.trigger(2, 1)
                fixture.server.takeRequest()
                repeat(2) { assertThat(fixture.server.takeRequest().getHeader("Authorization")).isEqualTo("Bearer $token") }
                assertThat(fixture.server.requestCount).isEqualTo(3)
            }
        }
    }

    @Test
    fun `token endpoint failures preserve auth classification and suppress logins across clients`() {
        listOf(400, 401, 403, 404, 302, 408, 429, 503, 201).forEach { status ->
            AirflowAuthFixture().use { fixture ->
                fixture.server.enqueue(MockResponse().setResponseCode(status).setBody("SECRET_SENTINEL"))
                val expected =
                    if (status in
                        setOf(408, 429, 503, 201)
                    ) {
                        AirflowTemporarilyUnavailableException::class.java
                    } else {
                        AirflowTriggerRejectedException::class.java
                    }
                assertThatThrownBy { fixture.manual.trigger(1) }
                    .isInstanceOf(expected)
                    .hasStackTraceContaining("Airflow")
                    .isInstanceOfSatisfying(Throwable::class.java) {
                        assertThat(it.stackTraceToString()).doesNotContain("SECRET_SENTINEL", fixture.properties.baseUrl)
                    }
                assertThatThrownBy { fixture.purchase.trigger(2, 1) }.isInstanceOf(expected)
                assertThat(fixture.server.requestCount).isEqualTo(1)
            }
        }
    }

    @Test
    fun `existing 408 classification differs by manual DAG`() {
        server.enqueue(MockResponse().setResponseCode(408))
        assertThatThrownBy { client.trigger(1) }.isInstanceOf(AirflowTriggerRejectedException::class.java)
        repeat(3) { server.enqueue(MockResponse().setResponseCode(408)) }
        assertThatThrownBy { purchaseItemClient.trigger(2, 1) }.isInstanceOf(AirflowTemporarilyUnavailableException::class.java)
        assertThat(requestsMade()).isEqualTo(4)
    }

    @Test
    fun trigger_disabledWithoutCredentials_rejectsWithoutHttp() {
        val properties = disabledProperties()
        val disabled = AirflowManualCollectionClient(properties, tokens)
        assertThatThrownBy { disabled.trigger(1L) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED)
            }
        assertThat(requestsMade()).isZero()
    }

    @Test
    fun purchaseItemTrigger_disabledWithoutCredentials_rejectsWithoutHttp() {
        val properties = disabledProperties()
        val disabled = AirflowPurchaseItemManualCollectionClient(properties, tokens)
        assertThatThrownBy { disabled.trigger(1L, 1L) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED)
            }
        assertThat(requestsMade()).isZero()
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `initial and refreshed manual tokens may each take more than three seconds`(purchase: Boolean) {
        AirflowAuthFixture(readTimeout = Duration.ofSeconds(5)).use { fixture ->
            val first = fixture.enqueueToken(delayMillis = 3300)
            fixture.server.enqueue(MockResponse().setResponseCode(401))
            val second = fixture.enqueueToken(delayMillis = 3300)
            fixture.server.enqueue(MockResponse().setResponseCode(409))
            val start = System.nanoTime()
            if (purchase) fixture.purchase.trigger(72, 3) else fixture.manual.trigger(72)
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofSeconds(6))
            val requests = List(4) { fixture.server.takeRequest(1, TimeUnit.SECONDS)!! }
            assertThat(requests[0].path).isEqualTo("/auth/token")
            assertThat(requests[2].path).isEqualTo("/auth/token")
            val original = requests[1]
            val retried = requests[3]
            assertThat(original.method).isEqualTo("POST")
            assertThat(retried.method).isEqualTo(original.method)
            assertThat(retried.path).isEqualTo(original.path)
            val body = original.body.readUtf8()
            assertThat(retried.body.readUtf8()).isEqualTo(body)
            assertThat(body).contains(if (purchase) "mate-purchase-item-manual-72-g3" else "mate-base-amount-manual-72")
            assertThat(original.getHeader("Authorization")).isEqualTo("Bearer $first")
            assertThat(retried.getHeader("Authorization")).isEqualTo("Bearer $second")
            assertThat(fixture.server.requestCount).isEqualTo(4)
        }
    }

    private fun disabledProperties() =
        AirflowProperties(
            enabled = false,
            baseUrl = server.url("/").toString(),
            username = "",
            password = "",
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

/** 실제 토큰 HTTP와 세 클라이언트의 연동만 검증하는 합성 계정 fixture다. */
internal class AirflowAuthFixture(
    readTimeout: Duration = Duration.ofSeconds(1),
) : AutoCloseable {
    val server = MockWebServer().apply { start() }
    val properties =
        AirflowProperties(
            baseUrl = server.url("/").toString(),
            username = "synthetic-user",
            password = "synthetic-password",
            manualDagId = "manual-base-amount",
            purchaseItemManualDagId = "manual-purchase-item",
            connectTimeout = Duration.ofSeconds(1),
            readTimeout = readTimeout,
            retryDelay = 0,
            enabled = true,
        )
    val clock: Clock = Clock.systemUTC()
    val tokenClient = AirflowTokenClient(properties, clock)
    val tokens = AirflowAccessTokenProvider(tokenClient, clock)
    val manual = AirflowManualCollectionClient(properties, tokens)
    val purchase = AirflowPurchaseItemManualCollectionClient(properties, tokens)
    val range = AirflowRangeCollectionClient(properties, tokens)
    val work =
        NaraRangeDispatchWork(
            1,
            2,
            3,
            "mate_range_attempt_3",
            UUID.randomUUID(),
            NaraRangeDispatchAction.POST,
            clock.instant().plusSeconds(60),
        )
    val rangeBody =
        """{"dag_id":"nara_bid_backfill_sync","dag_run_id":"mate_range_attempt_3",
            "conf":{"requestId":"1","targetId":"2","attemptId":"3"}}"""
    private var sequence = 0

    fun enqueueToken(delayMillis: Long = 0): String {
        fun encoded(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
        val header = encoded("{\"alg\":\"HS256\"}")
        val payload = encoded("{\"exp\":${clock.instant().plusSeconds(600).epochSecond},\"jti\":${++sequence}}")
        val signature = encoded("synthetic-signature")
        val token = "$header.$payload.$signature"
        server.enqueue(
            MockResponse().setResponseCode(201).setBody("{\"access_token\":\"$token\"}").setBodyDelay(delayMillis, TimeUnit.MILLISECONDS),
        )
        return token
    }

    override fun close() {
        range.close()
        tokens.close()
        tokenClient.close()
        server.shutdown()
    }
}
