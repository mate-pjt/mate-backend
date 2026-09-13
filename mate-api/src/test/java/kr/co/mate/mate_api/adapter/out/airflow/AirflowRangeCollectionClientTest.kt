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
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

class AirflowRangeCollectionClientTest {
    private val server = MockWebServer().apply { start() }
    private val client =
        AirflowRangeCollectionClient(
            AirflowProperties(
                server.url("/").toString(),
                "unused",
                "unused",
                "test-token",
                Duration.ofSeconds(3),
                Duration.ofSeconds(10),
                0,
                enabled = true,
            ),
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
                    authToken = "test-token",
                    connectTimeout = Duration.ofSeconds(3),
                    readTimeout = Duration.ofSeconds(10),
                    retryDelay = 0,
                    enabled = false,
                ),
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
