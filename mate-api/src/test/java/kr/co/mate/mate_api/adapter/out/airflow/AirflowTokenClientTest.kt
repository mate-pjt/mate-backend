package kr.co.mate.mate_api.adapter.out.airflow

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
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class AirflowTokenClientTest {
    private val server = MockWebServer().apply { start() }
    private val now = Instant.parse("2026-01-01T00:00:00Z")
    private val client = AirflowTokenClient(server.url("/").toUri(), "SYNTHETIC_USER", "SECRET_SENTINEL", Clock.fixed(now, ZoneOffset.UTC))

    @AfterEach
    fun close() {
        client.close()
        server.shutdown()
    }

    @Test
    fun `fixed login endpoint sends JSON and caches at most one hour minus sixty seconds`() {
        server.enqueue(success(jwt(now.plusSeconds(7200).epochSecond)))
        val issued = client.issue(deadline()).get(2, TimeUnit.SECONDS)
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
        assertThat(client.issue(deadline()).get(2, TimeUnit.SECONDS).cacheUntil).isEqualTo(now.plusSeconds(540))
        server.enqueue(MockResponse().setResponseCode(201).setBody(body.padEnd(16385, ' ')))
        assertFailure(AirflowAuthFailure.TRANSIENT)
    }

    @Test
    fun `whole response is cancelled within three seconds even when caller permits longer`() {
        server.enqueue(success(jwt(now.plusSeconds(600).epochSecond)).setBodyDelay(4, TimeUnit.SECONDS))
        val start = System.nanoTime()
        assertFailure(AirflowAuthFailure.TRANSIENT, AirflowRequestDeadline.after(Duration.ofSeconds(15)))
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(2500), Duration.ofSeconds(4))
    }

    @Test
    fun `caller deadline limits issuance and expired deadline starts no HTTP`() {
        var nanos = 0L
        val expired = AirflowRequestDeadline.after(Duration.ofNanos(1)) { nanos }
        nanos = 1
        assertFailure(AirflowAuthFailure.TRANSIENT, expired)
        assertThat(server.requestCount).isZero()
        server.enqueue(success(jwt(now.plusSeconds(600).epochSecond)).setBodyDelay(1, TimeUnit.SECONDS))
        val start = System.nanoTime()
        assertFailure(AirflowAuthFailure.TRANSIENT, AirflowRequestDeadline.after(Duration.ofMillis(100)))
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(800))
    }

    private fun assertFailure(
        expected: AirflowAuthFailure,
        deadline: AirflowRequestDeadline = deadline(),
    ) {
        val error = assertThrows<ExecutionException> { client.issue(deadline).get(4, TimeUnit.SECONDS) }.cause as AirflowAuthException
        assertThat(error.failure).isEqualTo(expected)
        assertThat(error.cause).isNull()
        assertThat(error.suppressed).isEmpty()
        assertThat(error.stackTraceToString()).doesNotContain("SECRET_SENTINEL", server.url("/").toString())
    }

    private fun deadline() = AirflowRequestDeadline.after(Duration.ofSeconds(3))

    private fun success(token: String) = MockResponse().setResponseCode(201).setBody(response(token))

    private fun response(token: String) = "{\"access_token\":\"$token\"}"

    private fun jwt(exp: Any?): String {
        fun encoded(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
        return "${encoded("{\"alg\":\"HS256\"}")}.${encoded(if (exp == null) "{}" else "{\"exp\":$exp}")}.${encoded("synthetic-signature")}"
    }
}
