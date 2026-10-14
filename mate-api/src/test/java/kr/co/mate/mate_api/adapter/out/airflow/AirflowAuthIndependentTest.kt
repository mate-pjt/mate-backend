package kr.co.mate.mate_api.adapter.out.airflow

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchWork
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchOutcome
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.aop.support.AopUtils
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.retry.annotation.EnableRetry
import org.springframework.test.util.ReflectionTestUtils
import java.net.http.HttpClient
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Supplier

@ExtendWith(OutputCaptureExtension::class)
class AirflowAuthIndependentTest {
    private val server = MockWebServer().apply { start() }
    private val clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)
    private val properties =
        AirflowProperties(
            baseUrl = server.url("/").toString(),
            manualDagId = "manual-base",
            purchaseItemManualDagId = "manual-purchase",
            username = "SYNTHETIC_USERNAME_SENTINEL",
            password = "SYNTHETIC_PASSWORD_SENTINEL",
            connectTimeout = Duration.ofSeconds(1),
            readTimeout = Duration.ofSeconds(1),
            retryDelay = 0,
            enabled = true,
        )
    private val work = NaraRangeDispatchWork(1, 2, 3, "mate_range_attempt_3", UUID.randomUUID(), NaraRangeDispatchAction.POST, Instant.MAX)
    private val rangeBody =
        """{"dag_id":"nara_bid_backfill_sync","dag_run_id":"mate_range_attempt_3","conf":{"requestId":"1","targetId":"2","attemptId":"3"}}"""

    @AfterEach
    fun close() {
        server.shutdown()
    }

    @Test
    fun context_threeRealClients_shareLazySingletonAndReleaseOwnedResources() {
        lateinit var provider: AirflowAccessTokenProvider
        lateinit var tokenClient: AirflowTokenClient
        lateinit var range: AirflowRangeCollectionClient
        contextRunner().run { context ->
            provider = context.getBean(AirflowAccessTokenProvider::class.java)
            tokenClient = context.getBean(AirflowTokenClient::class.java)
            range = context.getBean(AirflowRangeCollectionClient::class.java)
            assertThat(context.getBeansOfType(AirflowAccessTokenProvider::class.java)).hasSize(1)
            assertThat(context.getBeansOfType(AirflowTokenClient::class.java)).hasSize(1)
            assertThat(server.requestCount).isZero()
            val token = enqueueToken(1)
            server.enqueue(MockResponse())
            server.enqueue(MockResponse().setResponseCode(409))
            server.enqueue(MockResponse().setBody(rangeBody))
            context.getBean(AirflowManualCollectionClient::class.java).trigger(7)
            context.getBean(AirflowPurchaseItemManualCollectionClient::class.java).trigger(8, 2)
            assertThat(range.execute(work)).isEqualTo(NaraRangeDispatchOutcome.MATCHED)
            assertThat(server.takeRequest().path).isEqualTo("/auth/token")
            repeat(3) { assertThat(server.takeRequest().getHeader("Authorization")).isEqualTo("Bearer $token") }
            assertThat(server.requestCount).isEqualTo(4)
        }
        assertThat(assertThrows<AirflowAuthException> { provider.get(deadline()) }.failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
        val error = assertThrows<ExecutionException> { tokenClient.issue().get(1, TimeUnit.SECONDS) }
        assertThat((error.cause as AirflowAuthException).failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
        val workers = ReflectionTestUtils.getField(tokenClient, "workers") as ExecutorService
        assertThat(workers.isShutdown).isTrue()
        assertThat(workers.awaitTermination(2, TimeUnit.SECONDS)).isTrue()
        assertThat((ReflectionTestUtils.getField(tokenClient, "requests") as Set<*>)).isEmpty()
        assertThat((ReflectionTestUtils.getField(range, "timer") as ScheduledExecutorService).isShutdown).isTrue()
        assertThat((ReflectionTestUtils.getField(range, "http") as HttpClient).awaitTermination(Duration.ofSeconds(2))).isTrue()
        assertThat(server.requestCount).isEqualTo(4)
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun trigger_outerRetryThen401Recovery_preservesBodyAndAccepts409(purchase: Boolean) {
        contextRunner().run { context ->
            val first = enqueueToken(1)
            server.enqueue(MockResponse().setResponseCode(429))
            server.enqueue(MockResponse().setResponseCode(401))
            val second = enqueueToken(2)
            server.enqueue(MockResponse().setResponseCode(409))
            val manual = context.getBean(AirflowManualCollectionClient::class.java)
            val item = context.getBean(AirflowPurchaseItemManualCollectionClient::class.java)
            assertThat(AopUtils.isAopProxy(if (purchase) item else manual)).isTrue()
            if (purchase) item.trigger(71, 4) else manual.trigger(71)
            val requests = List(5) { server.takeRequest(1, TimeUnit.SECONDS)!! }
            assertThat(requests.count { it.path == "/auth/token" }).isEqualTo(2)
            val dags = requests.filter { it.path != "/auth/token" }
            assertThat(dags.map { it.method }.distinct()).containsExactly("POST")
            assertThat(dags.map { it.path }.distinct()).hasSize(1)
            val bodies = dags.map { it.body.readUtf8() }
            assertThat(bodies.distinct()).hasSize(1)
            assertThat(bodies.first()).contains(if (purchase) "mate-purchase-item-manual-71-g4" else "mate-base-amount-manual-71")
            assertThat(dags.map { it.getHeader("Authorization") }).containsExactly("Bearer $first", "Bearer $first", "Bearer $second")
            assertThat(server.requestCount).isEqualTo(5)
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun trigger_second401_stopsOuterRetryAndHidesReflectedSecrets(
        purchase: Boolean,
        output: CapturedOutput,
    ) {
        contextRunner().run { context ->
            val first = enqueueToken(1)
            server.enqueue(MockResponse().setResponseCode(401).setBody("RAW_BODY_SENTINEL ${properties.password} $first"))
            val second = enqueueToken(2)
            server.enqueue(MockResponse().setResponseCode(401).setBody("RAW_BODY_SENTINEL ${properties.username} $second"))
            val manual = context.getBean(AirflowManualCollectionClient::class.java)
            val item = context.getBean(AirflowPurchaseItemManualCollectionClient::class.java)
            val error = assertThrows<AirflowTriggerRejectedException> { if (purchase) item.trigger(9, 1) else manual.trigger(9) }
            assertThat(error.statusCode).isEqualTo(401)
            assertThat(error.cause?.cause).isNull()
            assertThat(error.cause?.suppressed).isEmpty()
            assertThat(error.suppressed).isEmpty()
            assertThat(error.stackTraceToString())
                .doesNotContain(first, second, properties.password, properties.username, "RAW_BODY_SENTINEL", properties.baseUrl)
            assertThrows<AirflowTriggerRejectedException> { if (purchase) manual.trigger(10) else item.trigger(10, 1) }
            assertThat(server.requestCount).isEqualTo(4)
            assertThat(output.all).doesNotContain(first, second, properties.password, properties.username, "RAW_BODY_SENTINEL")
        }
    }

    @ParameterizedTest
    @EnumSource(NaraRangeDispatchAction::class)
    fun execute_refreshConsumesRemainingDeadline_neverSendsSecondDag(action: NaraRangeDispatchAction) {
        val nanos = AtomicLong()
        val issued = AtomicInteger()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    nanos.set(Duration.ofSeconds(14).toNanos())
                    return MockResponse().setResponseCode(401)
                }
            }
        AirflowAccessTokenProvider({
            if (issued.incrementAndGet() == 2) {
                nanos.addAndGet(Duration.ofSeconds(1).toNanos())
            }
            CompletableFuture.completedFuture(AirflowIssuedToken("synthetic-${issued.get()}", Instant.MAX))
        }, clock, nanos::get).use { tokens ->
            val range = AirflowRangeCollectionClient(properties, tokens, nanos::get)
            try {
                assertThat(range.execute(work.copy(action = action))).isEqualTo(NaraRangeDispatchOutcome.UNKNOWN)
                assertThat(issued.get()).isEqualTo(2)
                assertThat(server.takeRequest(1, TimeUnit.SECONDS)!!.method).isEqualTo(action.name)
                assertThat(server.takeRequest(200, TimeUnit.MILLISECONDS)).isNull()
                assertThat(server.requestCount).isEqualTo(1)
            } finally {
                range.close()
            }
        }
    }

    @ParameterizedTest
    @EnumSource(NaraRangeDispatchAction::class)
    fun execute_first401AtDeadline_startsNoRefresh(action: NaraRangeDispatchAction) {
        val nanos = AtomicLong()
        val issued = AtomicInteger()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    nanos.set(Duration.ofSeconds(15).toNanos())
                    return MockResponse().setResponseCode(401)
                }
            }
        AirflowAccessTokenProvider({
            issued.incrementAndGet()
            CompletableFuture.completedFuture(AirflowIssuedToken("synthetic-token", Instant.MAX))
        }, clock, nanos::get).use { tokens ->
            val range = AirflowRangeCollectionClient(properties, tokens, nanos::get)
            try {
                assertThat(range.execute(work.copy(action = action))).isEqualTo(NaraRangeDispatchOutcome.UNKNOWN)
                assertThat(issued.get()).isEqualTo(1)
                assertThat(server.takeRequest(1, TimeUnit.SECONDS)!!.method).isEqualTo(action.name)
                assertThat(server.takeRequest(200, TimeUnit.MILLISECONDS)).isNull()
                assertThat(server.requestCount).isEqualTo(1)
            } finally {
                range.close()
            }
        }
    }

    @Test
    fun execute_redirect_rejectsWithoutForwardingBearerOrRefreshing() {
        contextRunner().run { context ->
            val token = enqueueToken(1)
            server.enqueue(
                MockResponse().setResponseCode(307).setHeader("Location", server.url("/stolen")),
            )
            server.enqueue(MockResponse().setBody(rangeBody))
            val range = context.getBean(AirflowRangeCollectionClient::class.java)
            assertThat(range.execute(work)).isEqualTo(NaraRangeDispatchOutcome.REJECTED)
            assertThat(range.execute(work)).isEqualTo(NaraRangeDispatchOutcome.MATCHED)
            assertThat(server.takeRequest().path).isEqualTo("/auth/token")
            repeat(2) {
                val request = server.takeRequest()
                assertThat(request.path).isEqualTo("/api/v2/dags/nara_bid_backfill_sync/dagRuns")
                assertThat(request.getHeader("Authorization")).isEqualTo("Bearer $token")
            }
            assertThat(server.requestCount).isEqualTo(3)
        }
    }

    private fun deadline() = AirflowRequestDeadline.after(Duration.ofSeconds(3))

    @Test
    fun get_allEarlierWaitersTimedOut_lateCallerJoinsRealHttpAndReusesCache() {
        val received = CountDownLatch(1)
        val release = CountDownLatch(1)
        val token = syntheticToken(17)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    received.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    return MockResponse().setResponseCode(201).setBody("{\"access_token\":\"$token\"}")
                }
            }
        AirflowTokenClient(properties.copy(readTimeout = Duration.ofSeconds(5)), clock).use { client ->
            AirflowAccessTokenProvider(client, clock).use { provider ->
                val callers = Executors.newSingleThreadExecutor()
                try {
                    val expired = assertThrows<AirflowAuthException> { provider.get(AirflowRequestDeadline.after(Duration.ofMillis(300))) }
                    assertThat(expired.failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
                    assertThat(received.await(2, TimeUnit.SECONDS)).isTrue()
                    val waitingThread = AtomicReference<Thread>()
                    val late =
                        callers.submit<AirflowAccessToken> {
                            waitingThread.set(Thread.currentThread())
                            provider.get()
                        }
                    // 늦은 caller가 아직 끝나지 않은 공유 future에서 기다리는 것을 확인한 뒤 HTTP를 완료한다.
                    await().atMost(Duration.ofSeconds(2)).until { waitingThread.get()?.state == Thread.State.WAITING }
                    assertThat(late.isDone).isFalse()
                    release.countDown()
                    val access = late.get(2, TimeUnit.SECONDS)
                    assertThat(access.value).isEqualTo(token)
                    assertThat(provider.get()).isSameAs(access)
                    assertThat(server.takeRequest(1, TimeUnit.SECONDS)!!.path).isEqualTo("/auth/token")
                    assertThat(server.requestCount).isEqualTo(1)
                } finally {
                    release.countDown()
                    callers.shutdownNow()
                }
            }
        }
    }

    private fun enqueueToken(sequence: Int): String {
        val token = syntheticToken(sequence)
        server.enqueue(MockResponse().setResponseCode(201).setBody("{\"access_token\":\"$token\"}"))
        return token
    }

    private fun syntheticToken(sequence: Int): String {
        fun encode(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
        val header = encode("{\"alg\":\"HS256\"}")
        val payload = encode("{\"exp\":${clock.instant().plusSeconds(600).epochSecond},\"jti\":$sequence}")
        return "$header.$payload.c2ln"
    }

    private fun contextRunner() =
        ApplicationContextRunner()
            .withUserConfiguration(RealClients::class.java)
            .withBean(AirflowProperties::class.java, Supplier { properties })
            .withBean(Clock::class.java, Supplier { clock })
            .withPropertyValues("mate.api.airflow.retry-delay=0")

    @Configuration(proxyBeanMethods = false)
    @EnableRetry(proxyTargetClass = true)
    @Import(
        AirflowTokenClient::class,
        AirflowAccessTokenProvider::class,
        AirflowManualCollectionClient::class,
        AirflowPurchaseItemManualCollectionClient::class,
        AirflowRangeCollectionClient::class,
    )
    class RealClients
}
