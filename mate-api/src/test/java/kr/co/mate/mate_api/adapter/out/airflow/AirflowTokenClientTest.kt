package kr.co.mate.mate_api.adapter.out.airflow

import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.apache.hc.client5.http.io.HttpClientConnectionOperator
import org.apache.hc.core5.util.Timeout
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.test.util.ReflectionTestUtils
import tools.jackson.databind.json.JsonMapper
import java.lang.reflect.Proxy
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class AirflowTokenClientTest {
    private val server = MockWebServer().apply { start() }
    private val now = Instant.parse("2026-01-01T00:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val properties =
        AirflowProperties(
            baseUrl = server.url("/").toString(),
            manualDagId = "manual",
            purchaseItemManualDagId = "purchase",
            username = "SYNTHETIC_USER",
            password = "SECRET_SENTINEL",
            connectTimeout = Duration.ofSeconds(3),
            readTimeout = Duration.ofSeconds(10),
            retryDelay = 0,
            enabled = true,
        )
    private val client = AirflowTokenClient(properties, clock)

    @AfterEach
    fun close() {
        client.close()
        server.shutdown()
    }

    @Test
    fun `fixed login endpoint sends JSON and caches at most one hour minus sixty seconds`() {
        server.enqueue(success(jwt(now.plusSeconds(7200).epochSecond)))
        val issued = client.issue().get(2, TimeUnit.SECONDS)
        val request = server.takeRequest()
        assertThat(request.path).isEqualTo("/auth/token")
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.getHeader("Authorization")).isNull()
        val body = JsonMapper.builder().build().readTree(request.body.readUtf8())
        assertThat(body.size()).isEqualTo(2)
        assertThat(body.path("username").asText()).isEqualTo("SYNTHETIC_USER")
        assertThat(body.path("password").asText()).isEqualTo("SECRET_SENTINEL")
        assertThat(issued.cacheUntil).isEqualTo(now.plusSeconds(3540))
        assertThat(issued.toString()).doesNotContain(issued.value, "SECRET_SENTINEL")
    }

    @Test
    fun `invalid success and exp values fail safely`() {
        listOf(
            "not-json SECRET_SENTINEL",
            "{}",
            "{\"access_token\":7}",
            "{\"access_token\":\"not.a.jwt\"}",
            response(jwt(now.plusSeconds(60).epochSecond)),
            response(jwt(null)),
            response(jwt("99999999999999999999999999999")),
            response(jwt("1.5")),
            response(jwt("\"123\"")),
            response(jwt(now.minusSeconds(1).epochSecond)),
        ).forEach { body ->
            server.enqueue(MockResponse().setResponseCode(201).setBody(body))
            assertFailure(AirflowAuthFailure.TRANSIENT)
        }
    }

    @Test
    fun `status classifications do not read bodies and never follow credential redirect`() {
        listOf(400, 401, 403, 404, 302, 307, 308).forEach { status ->
            server.enqueue(MockResponse().setResponseCode(status).setHeader("Location", server.url("/stolen")).setBody("SECRET_SENTINEL"))
            assertFailure(AirflowAuthFailure.REJECTED)
        }
        listOf(200, 204, 408, 429, 500, 503).forEach { status ->
            server.enqueue(MockResponse().setResponseCode(status).setBody("SECRET_SENTINEL"))
            assertFailure(AirflowAuthFailure.TRANSIENT)
        }
        assertThat(server.requestCount).isEqualTo(13)
        repeat(13) { assertThat(server.takeRequest().path).isEqualTo("/auth/token") }
    }

    @Test
    fun `body byte boundary accepts sixteen kibibytes and cancels larger response`() {
        val body = response(jwt(now.plusSeconds(600).epochSecond))
        server.enqueue(MockResponse().setResponseCode(201).setBody(body.padEnd(16384, ' ')))
        assertThat(client.issue().get(2, TimeUnit.SECONDS).cacheUntil).isEqualTo(now.plusSeconds(540))
        server.enqueue(MockResponse().setResponseCode(201).setBody(body.padEnd(16385, ' ')))
        assertFailure(AirflowAuthFailure.TRANSIENT)
    }

    @ParameterizedTest
    @ValueSource(ints = [16384, 16385])
    fun issue_multibyteJson_appliesByteLimitInsteadOfCharacterCount(size: Int) {
        val document = """{"access_token":"${jwt(now.plusSeconds(600).epochSecond)}","note":"${"가".repeat(5000)}"}"""
        val body = document + " ".repeat(size - document.toByteArray(Charsets.UTF_8).size)
        assertThat(body.toByteArray(Charsets.UTF_8)).hasSize(size)
        assertThat(body.length).isLessThan(16384)
        server.enqueue(MockResponse().setResponseCode(201).setBody(body))
        if (size == 16384) {
            assertThat(client.issue().get(2, TimeUnit.SECONDS).cacheUntil).isEqualTo(now.plusSeconds(540))
        } else {
            assertFailure(AirflowAuthFailure.TRANSIENT)
        }
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `streamed size limit applies to chunked and absent content length`() {
        val body = response(jwt(now.plusSeconds(600).epochSecond))
        listOf(true, false).forEach { chunked ->
            listOf(16384, 16385).forEach { size ->
                val padded = body.padEnd(size, ' ')
                val response = MockResponse().setResponseCode(201)
                if (chunked) {
                    response.setChunkedBody(padded, 1024)
                } else {
                    response.setBody(padded).removeHeader("Content-Length").setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
                }
                server.enqueue(response)
                if (size == 16384) {
                    assertThat(client.issue().get(2, TimeUnit.SECONDS).cacheUntil).isEqualTo(now.plusSeconds(540))
                } else {
                    assertFailure(AirflowAuthFailure.TRANSIENT)
                }
            }
        }
    }

    @Test
    fun `healthy response taking more than three seconds succeeds`() {
        server.enqueue(success(jwt(now.plusSeconds(600).epochSecond)).setBodyDelay(3300, TimeUnit.MILLISECONDS))
        val start = System.nanoTime()
        assertThat(client.issue().get(5, TimeUnit.SECONDS).cacheUntil).isEqualTo(now.plusSeconds(540))
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofSeconds(3))
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `continuously progressing chunked response may exceed both read timeout and three seconds`() {
        val body = response(jwt(now.plusSeconds(600).epochSecond))
        server.enqueue(MockResponse().setResponseCode(201).setChunkedBody(body, 20).throttleBody(20, 600, TimeUnit.MILLISECONDS))
        AirflowTokenClient(properties.copy(readTimeout = Duration.ofMillis(1500)), clock).use { timed ->
            val start = System.nanoTime()
            assertThat(timed.issue().get(10, TimeUnit.SECONDS).cacheUntil).isEqualTo(now.plusSeconds(540))
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofSeconds(3))
        }
    }

    @ParameterizedTest
    @CsvSource("150,false", "150,true", "400,false", "400,true")
    fun issue_delayedValidResponse_readTimeoutDeterminesFailureOrSuccess(
        millis: Long,
        delayHeaders: Boolean,
    ) {
        val token = jwt(now.plusSeconds(600).epochSecond)

        fun delayedResponse(): MockResponse =
            success(token).apply {
                if (delayHeaders) setHeadersDelay(1, TimeUnit.SECONDS) else setBodyDelay(1, TimeUnit.SECONDS)
            }
        AirflowTokenClient(properties.copy(readTimeout = Duration.ofMillis(millis)), clock).use { timed ->
            server.enqueue(delayedResponse())
            val issued = timed.issue()
            assertThat(server.takeRequest(5, TimeUnit.SECONDS)!!.path).isEqualTo("/auth/token")
            val error = assertThrows<ExecutionException> { issued.get(5, TimeUnit.SECONDS) }.cause as AirflowAuthException
            assertThat(error.failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
            assertThat(error.cause).isNull()
            assertThat(error.suppressed).isEmpty()
        }
        // 같은 정상 응답이 충분한 읽기 제한에서는 성공해야 연결·인증·fixture 오류를 timeout으로 오인하지 않는다.
        AirflowTokenClient(properties.copy(readTimeout = Duration.ofSeconds(2)), clock).use { patient ->
            server.enqueue(delayedResponse())
            val issued = patient.issue()
            assertThat(server.takeRequest(5, TimeUnit.SECONDS)!!.path).isEqualTo("/auth/token")
            val received = issued.get(5, TimeUnit.SECONDS)
            assertThat(received.value).isEqualTo(token)
            assertThat(received.cacheUntil).isEqualTo(now.plusSeconds(540))
        }
        assertThat(server.requestCount).isEqualTo(2)
    }

    @ParameterizedTest
    @ValueSource(longs = [175, 725])
    fun `connection timeout reaches the Apache operator and is sanitized without HTTP retry`(millis: Long) {
        val timeout = AtomicReference<Timeout>()
        val calls =
            java.util.concurrent.atomic
                .AtomicInteger()
        val operator =
            Proxy.newProxyInstance(
                HttpClientConnectionOperator::class.java.classLoader,
                arrayOf(HttpClientConnectionOperator::class.java),
            ) { _, method, args ->
                check(method.name == "connect")
                calls.incrementAndGet()
                timeout.set(args.filterIsInstance<Timeout>().single())
                throw SocketTimeoutException("SECRET_SENTINEL")
            }
        AirflowTokenClient(properties.copy(connectTimeout = Duration.ofMillis(millis)), clock).use { timed ->
            val http = ReflectionTestUtils.getField(timed, "http")!!
            val manager = ReflectionTestUtils.getField(http, "connManager")!!
            ReflectionTestUtils.setField(manager, "connectionOperator", operator)
            val error = assertThrows<ExecutionException> { timed.issue().get(2, TimeUnit.SECONDS) }.cause as AirflowAuthException
            assertThat(error.failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
            assertThat(error.cause).isNull()
            assertThat(error.suppressed).isEmpty()
            assertThat(error.stackTraceToString()).doesNotContain("SECRET_SENTINEL", properties.baseUrl)
        }
        assertThat(timeout.get()).isEqualTo(Timeout.ofMilliseconds(millis))
        assertThat(calls.get()).isEqualTo(1)
        assertThat(server.requestCount).isZero()
    }

    @Test
    fun `connection refusal is a safe transient error`() {
        val port = ServerSocket(0).use { it.localPort }
        AirflowTokenClient(properties.copy(baseUrl = "http://127.0.0.1:$port"), clock).use { refused ->
            val error = assertThrows<ExecutionException> { refused.issue().get(2, TimeUnit.SECONDS) }.cause as AirflowAuthException
            assertThat(error.failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
            assertThat(error.cause).isNull()
            assertThat(error.suppressed).isEmpty()
        }
    }

    @Test
    fun `redirect never forwards credentials to a second origin`() {
        MockWebServer().use { destination ->
            destination.start()
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", destination.url("/stolen")))
            assertFailure(AirflowAuthFailure.REJECTED)
            assertThat(destination.takeRequest(200, TimeUnit.MILLISECONDS)).isNull()
            assertThat(destination.requestCount).isZero()
            assertThat(server.requestCount).isEqualTo(1)
        }
    }

    @Test
    fun `cancel and close before worker execution prevent late HTTP`() {
        listOf(false, true).forEach { close ->
            AirflowTokenClient(properties, clock).use { pending ->
                val original = ReflectionTestUtils.getField(pending, "workers") as ExecutorService
                original.shutdownNow()
                val queued = Executors.newSingleThreadExecutor()
                val started = CountDownLatch(1)
                val release = CountDownLatch(1)
                queued.submit {
                    started.countDown()
                    release.await()
                }
                assertThat(started.await(1, TimeUnit.SECONDS)).isTrue()
                ReflectionTestUtils.setField(pending, "workers", queued)
                try {
                    val issued = pending.issue()
                    if (close) pending.close() else issued.cancel(true)
                    release.countDown()
                    queued.shutdown()
                    assertThat(queued.awaitTermination(2, TimeUnit.SECONDS)).isTrue()
                    assertThat(issued.isCancelled).isTrue()
                    assertThat(ReflectionTestUtils.getField(pending, "requests") as Set<*>).isEmpty()
                    assertThat(server.requestCount).isZero()
                } finally {
                    release.countDown()
                    queued.shutdownNow()
                }
            }
        }
    }

    @Test
    fun `disabled client accepts blank credentials and performs no HTTP`() {
        AirflowTokenClient(properties.copy(enabled = false, baseUrl = "", username = "", password = ""), clock).use { disabled ->
            val error = assertThrows<ExecutionException> { disabled.issue().get(1, TimeUnit.SECONDS) }.cause as AirflowAuthException
            assertThat(error.failure).isEqualTo(AirflowAuthFailure.REJECTED)
            assertThat(server.requestCount).isZero()
        }
    }

    private fun assertFailure(expected: AirflowAuthFailure) {
        val error = assertThrows<ExecutionException> { client.issue().get(4, TimeUnit.SECONDS) }.cause as AirflowAuthException
        assertThat(error.failure).isEqualTo(expected)
        assertThat(error.cause).isNull()
        assertThat(error.suppressed).isEmpty()
        assertThat(error.stackTraceToString()).doesNotContain("SECRET_SENTINEL", server.url("/").toString())
    }

    private fun success(token: String) = MockResponse().setResponseCode(201).setBody(response(token))

    private fun response(token: String) = "{\"access_token\":\"$token\"}"

    private fun jwt(exp: Any?): String {
        fun encoded(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
        return "${encoded("{\"alg\":\"HS256\"}")}.${encoded(if (exp == null) "{}" else "{\"exp\":$exp}")}.${encoded("synthetic-signature")}"
    }
}
