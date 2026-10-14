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
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class AirflowRangeCollectionClientTest {
    private val server = MockWebServer().apply { start() }
    private val tokens =
        AirflowAccessTokenProvider(
            { CompletableFuture.completedFuture(AirflowIssuedToken("test-token", Instant.MAX)) },
            Clock.systemUTC(),
        )
    private val client =
        AirflowRangeCollectionClient(
            AirflowProperties(
                server.url("/").toString(),
                "unused",
                "unused",
                "synthetic-user",
                "synthetic-password",
                Duration.ofSeconds(3),
                Duration.ofSeconds(10),
                0,
                enabled = true,
            ),
            tokens,
        )
    private val work =
        NaraRangeDispatchWork(
            1,
            2,
            3,
            "mate_range_attempt_3",
            UUID.randomUUID(),
            NaraRangeDispatchAction.POST,
            Instant.now().plusSeconds(30),
        )
    private val body =
        """{"dag_id":"nara_bid_backfill_sync","dag_run_id":"mate_range_attempt_3",
            "conf":{"requestId":"1","targetId":"2","attemptId":"3"}}"""

    @AfterEach fun close() {
        client.close()
        tokens.close()
        server.shutdown()
    }

    @Test fun `post sends only immutable IDs with null logical date and confirms actual matching body`() {
        server.enqueue(MockResponse().setBody(body))
        assertThat(client.execute(work)).isEqualTo(NaraRangeDispatchOutcome.MATCHED)
        val request = server.takeRequest()
        assertThat(request.path).isEqualTo("/api/v2/dags/nara_bid_backfill_sync/dagRuns")
        assertThat(request.method).isEqualTo("POST")
        val tree = JsonMapper.builder().build().readTree(request.body.readUtf8())
        assertThat(tree.size()).isEqualTo(3)
        assertThat(tree.path("logical_date").isNull).isTrue()
        assertThat(tree.path("conf").size()).isEqualTo(3)
        assertThat(tree.path("conf").path("requestId").isString).isTrue()
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test fun `disabled runtime rejects post and get without sending HTTP despite valid connection settings`() {
        val disabledClient =
            AirflowRangeCollectionClient(
                AirflowProperties(
                    baseUrl = server.url("/").toString(),
                    manualDagId = "unused",
                    purchaseItemManualDagId = "unused",
                    username = "synthetic-user",
                    password = "synthetic-password",
                    connectTimeout = Duration.ofSeconds(3),
                    readTimeout = Duration.ofSeconds(10),
                    retryDelay = 0,
                    enabled = false,
                ),
                tokens,
            )
        try {
            for (action in listOf(NaraRangeDispatchAction.POST, NaraRangeDispatchAction.GET)) {
                assertThat(assertThrows<MateException> { disabledClient.execute(work.copy(action = action)) }.errorCode)
                    .isEqualTo(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED)
            }
            assertThat(server.requestCount).isZero()
        } finally {
            disabledClient.close()
        }
    }

    @Test fun `409 empty success malformed response and 404 never imply submission confirmation`() {
        listOf(
            MockResponse().setResponseCode(409),
            MockResponse(),
            MockResponse().setBody("not-json"),
            MockResponse().setResponseCode(503),
        ).forEach {
            server.enqueue(it)
            assertThat(client.execute(work)).isEqualTo(NaraRangeDispatchOutcome.UNKNOWN)
        }
        server.enqueue(MockResponse().setResponseCode(404))
        assertThat(client.execute(work.copy(action = NaraRangeDispatchAction.GET))).isEqualTo(NaraRangeDispatchOutcome.NOT_FOUND)
        assertThat(server.requestCount).isEqualTo(5)
    }

    @Test fun `get verifies exact canonical conf and rejects foreign DAG extra fields and numeric IDs`() {
        listOf(
            body.replace("attempt_3", "attempt_4"),
            body.replace("\"3\"", "3"),
            body.replace("\"requestId\":\"1\"", "\"extra\":true,\"requestId\":\"1\""),
            body.replace("nara_bid_backfill_sync", "other"),
        ).forEach {
            server.enqueue(MockResponse().setBody(it))
            assertThat(client.execute(work.copy(action = NaraRangeDispatchAction.GET))).isEqualTo(NaraRangeDispatchOutcome.REJECTED)
        }
        server.enqueue(MockResponse().setBody(body))
        assertThat(client.execute(work.copy(action = NaraRangeDispatchAction.GET))).isEqualTo(NaraRangeDispatchOutcome.MATCHED)
        assertThat(server.takeRequest().path).endsWith("/mate_range_attempt_3")
    }

    @Test
    fun `post and get recover one 401 with identical method path and body`() {
        NaraRangeDispatchAction.entries.forEach { action ->
            AirflowAuthFixture().use { fixture ->
                val first = fixture.enqueueToken()
                fixture.server.enqueue(MockResponse().setResponseCode(401))
                val second = fixture.enqueueToken()
                fixture.server.enqueue(MockResponse().setBody(fixture.rangeBody))
                assertThat(fixture.range.execute(fixture.work.copy(action = action))).isEqualTo(NaraRangeDispatchOutcome.MATCHED)
                fixture.server.takeRequest()
                val original = fixture.server.takeRequest()
                fixture.server.takeRequest()
                val retry = fixture.server.takeRequest()
                assertThat(retry.method).isEqualTo(original.method)
                assertThat(retry.path).isEqualTo(original.path)
                assertThat(retry.body.readUtf8()).isEqualTo(original.body.readUtf8())
                assertThat(original.getHeader("Authorization")).isEqualTo("Bearer $first")
                assertThat(retry.getHeader("Authorization")).isEqualTo("Bearer $second")
                assertThat(fixture.server.requestCount).isEqualTo(4)
            }
        }
    }

    @Test
    fun `second 401 is rejected while 403 keeps shared token`() {
        AirflowAuthFixture().use { fixture ->
            repeat(2) {
                fixture.enqueueToken()
                fixture.server.enqueue(MockResponse().setResponseCode(401))
            }
            assertThat(fixture.range.execute(fixture.work)).isEqualTo(NaraRangeDispatchOutcome.REJECTED)
            assertThat(fixture.range.execute(fixture.work)).isEqualTo(NaraRangeDispatchOutcome.REJECTED)
            assertThat(fixture.server.requestCount).isEqualTo(4)
        }
        AirflowAuthFixture().use { fixture ->
            fixture.enqueueToken()
            fixture.server.enqueue(MockResponse().setResponseCode(403))
            fixture.server.enqueue(MockResponse().setBody(fixture.rangeBody))
            assertThat(fixture.range.execute(fixture.work)).isEqualTo(NaraRangeDispatchOutcome.REJECTED)
            assertThat(fixture.range.execute(fixture.work)).isEqualTo(NaraRangeDispatchOutcome.MATCHED)
            assertThat(fixture.server.requestCount).isEqualTo(3)
        }
    }

    @Test
    fun `auth 404 is rejected rather than dag not found and transient auth is unknown`() {
        listOf(404, 429).forEach { status ->
            AirflowAuthFixture().use { fixture ->
                fixture.server.enqueue(MockResponse().setResponseCode(status))
                val expected = if (status == 404) NaraRangeDispatchOutcome.REJECTED else NaraRangeDispatchOutcome.UNKNOWN
                assertThat(fixture.range.execute(fixture.work)).isEqualTo(expected)
                assertThat(fixture.server.requestCount).isEqualTo(1)
            }
        }
    }

    @Test
    fun `authentication and 401 recovery consume one total fifteen second deadline`() {
        AirflowAuthFixture(readTimeout = Duration.ofSeconds(3)).use { fixture ->
            val first = fixture.enqueueToken(delayMillis = 1000)
            fixture.server.enqueue(MockResponse().setResponseCode(401).setBody("rejected!").setBodyDelay(4, TimeUnit.SECONDS))
            val second = fixture.enqueueToken(delayMillis = 1000)
            fixture.server.enqueue(MockResponse().setBody(fixture.rangeBody).throttleBody(1, 1, TimeUnit.SECONDS))
            val start = System.nanoTime()
            assertThat(
                fixture.range.execute(fixture.work.copy(action = NaraRangeDispatchAction.GET)),
            ).isEqualTo(NaraRangeDispatchOutcome.UNKNOWN)
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofSeconds(14), Duration.ofSeconds(18))
            // 인증 복구는 마감보다 충분히 먼저 시작하고, 마지막 DAG body가 공통 마감을 넘도록 구성한다.
            assertThat(fixture.server.requestCount).isEqualTo(4)
            assertThat(fixture.server.takeRequest().path).isEqualTo("/auth/token")
            val original = fixture.server.takeRequest()
            assertThat(fixture.server.takeRequest().path).isEqualTo("/auth/token")
            val retried = fixture.server.takeRequest()
            assertThat(original.method).isEqualTo("GET")
            assertThat(retried.path).isEqualTo(original.path)
            assertThat(original.getHeader("Authorization")).isEqualTo("Bearer $first")
            assertThat(retried.getHeader("Authorization")).isEqualTo("Bearer $second")
            assertThat(fixture.server.takeRequest(200, TimeUnit.MILLISECONDS)).isNull()
        }
    }

    @Test
    fun `range stops at fifteen seconds while shared issuance still serves manual caller`() {
        AirflowAuthFixture(readTimeout = Duration.ofSeconds(20)).use { fixture ->
            val token = fixture.enqueueToken(delayMillis = 16500)
            fixture.server.enqueue(MockResponse().setResponseCode(409))
            val callers =
                java.util.concurrent.Executors
                    .newFixedThreadPool(2)
            try {
                val start = System.nanoTime()
                val range = callers.submit<NaraRangeDispatchOutcome> { fixture.range.execute(fixture.work) }
                assertThat(fixture.server.takeRequest(2, TimeUnit.SECONDS)!!.path).isEqualTo("/auth/token")
                val manual = callers.submit { fixture.manual.trigger(91) }
                assertThat(range.get(16, TimeUnit.SECONDS)).isEqualTo(NaraRangeDispatchOutcome.UNKNOWN)
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofSeconds(14), Duration.ofSeconds(16))
                manual.get(4, TimeUnit.SECONDS)
                val dag = fixture.server.takeRequest(1, TimeUnit.SECONDS)!!
                assertThat(dag.path).isEqualTo("/api/v2/dags/manual-base-amount/dagRuns")
                assertThat(dag.getHeader("Authorization")).isEqualTo("Bearer $token")
                assertThat(fixture.server.requestCount).isEqualTo(2)
            } finally {
                callers.shutdownNow()
            }
        }
    }

    @Test
    fun `expired deadline starts neither token issuance nor DAG HTTP`() {
        AirflowAuthFixture().use { fixture ->
            var reads = 0
            val timed =
                AirflowRangeCollectionClient(fixture.properties, fixture.tokens) {
                    if (reads++ == 0) 0L else Duration.ofSeconds(15).toNanos()
                }
            try {
                assertThat(timed.execute(fixture.work)).isEqualTo(NaraRangeDispatchOutcome.UNKNOWN)
                assertThat(fixture.server.requestCount).isZero()
            } finally {
                timed.close()
            }
        }
    }

    @Test
    fun `exact body size remains accepted and idle response is cancelled at ten seconds`() {
        server.enqueue(MockResponse().setBody(body.padEnd(262144, ' ')))
        assertThat(client.execute(work)).isEqualTo(NaraRangeDispatchOutcome.MATCHED)
        server.enqueue(MockResponse().setBody(body).setBodyDelay(11, TimeUnit.SECONDS))
        val start = System.nanoTime()
        assertThat(client.execute(work)).isEqualTo(NaraRangeDispatchOutcome.UNKNOWN)
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofSeconds(9), Duration.ofSeconds(12))
    }

    @Test fun `oversize body is cancelled without returning success`() {
        server.enqueue(MockResponse().setBody("x".repeat(262145)))
        assertThat(client.execute(work)).isEqualTo(NaraRangeDispatchOutcome.UNKNOWN)
    }

    @Test fun `slow continuous body is cancelled by absolute bound even before idle timeout`() {
        server.enqueue(MockResponse().setBody(body).throttleBody(1, 1, TimeUnit.SECONDS))
        val start = System.nanoTime()
        // GET에는 요청 body가 없어 MockWebServer의 요청 수신 throttle과 응답 body 지연을 섞지 않는다.
        assertThat(client.execute(work.copy(action = NaraRangeDispatchAction.GET))).isEqualTo(NaraRangeDispatchOutcome.UNKNOWN)
        val elapsed = Duration.ofNanos(System.nanoTime() - start)
        assertThat(elapsed).isGreaterThan(Duration.ofSeconds(13)).isLessThan(Duration.ofSeconds(20))
        assertThat(server.requestCount).isEqualTo(1)
    }
}
