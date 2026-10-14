package kr.co.mate.mate_api.adapter.out.airflow

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.test.util.ReflectionTestUtils
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class AirflowAccessTokenProviderTest {
    private var now = Instant.parse("2026-01-01T00:00:00Z")
    private var nanos = 0L
    private val clock =
        object : Clock() {
            override fun instant(): Instant = now

            override fun getZone(): ZoneId = ZoneOffset.UTC

            override fun withZone(zone: ZoneId): Clock = this
        }

    @Test
    fun `concurrent callers share one issue and short waiter does not cancel owner`() {
        val count = AtomicInteger()
        val started = CountDownLatch(1)
        val issuance = CompletableFuture<AirflowIssuedToken>()
        val provider =
            AirflowAccessTokenProvider({
                count.incrementAndGet()
                started.countDown()
                issuance
            }, clock)
        val callers = Executors.newFixedThreadPool(8)
        try {
            val owner = callers.submit<AirflowAccessToken> { provider.get(deadline()) }
            assertThat(started.await(1, TimeUnit.SECONDS)).isTrue()
            val others = (1..6).map { callers.submit<AirflowAccessToken> { provider.get(deadline()) } }
            assertThrows<AirflowAuthException> { provider.get(AirflowRequestDeadline.after(Duration.ofMillis(30))) }
            assertThat(issuance.isCancelled).isFalse()
            issuance.complete(token("one"))
            assertThat((others + owner).map { it.get(1, TimeUnit.SECONDS).generation }.distinct()).hasSize(1)
            assertThat(count.get()).isEqualTo(1)
        } finally {
            provider.close()
            callers.shutdownNow()
        }
    }

    @Test
    fun `cache renews at boundary and never returns expired value after failed refresh`() {
        val count = AtomicInteger()
        val provider =
            AirflowAccessTokenProvider({
                if (count.incrementAndGet() == 1) {
                    CompletableFuture.completedFuture(token("one"))
                } else {
                    CompletableFuture.failedFuture(AirflowAuthException(AirflowAuthFailure.TRANSIENT))
                }
            }, clock) { nanos }
        provider.use {
            assertThat(it.get(deadline()).value).isEqualTo("one")
            now = now.plusSeconds(99)
            assertThat(it.get(deadline()).value).isEqualTo("one")
            now = now.plusSeconds(1)
            repeat(
                3,
            ) {
                assertThat(
                    assertThrows<AirflowAuthException> { provider.get(deadline()) }.failure,
                ).isEqualTo(AirflowAuthFailure.TRANSIENT)
            }
            assertThat(count.get()).isEqualTo(2)
            nanos += Duration.ofSeconds(5).toNanos()
            assertThrows<AirflowAuthException> { it.get(deadline()) }
            assertThat(count.get()).isEqualTo(3)
        }
    }

    @Test
    fun `late 401 preserves replacement and second 401 suppresses current generation for five seconds`() {
        val count = AtomicInteger()
        val provider =
            AirflowAccessTokenProvider(
                issue = { CompletableFuture.completedFuture(token("token-${count.incrementAndGet()}")) },
                clock = clock,
                nanoTime = { nanos },
            )
        provider.use {
            val first = provider.get(deadline())
            provider.reject(first)
            val second = provider.get(deadline())
            provider.reject(first, terminal = true)
            assertThat(provider.get(deadline())).isSameAs(second)
            provider.reject(second, terminal = true)
            repeat(
                2,
            ) { assertThat(assertThrows<AirflowAuthException> { provider.get(deadline()) }.failure).isEqualTo(AirflowAuthFailure.REJECTED) }
            assertThat(count.get()).isEqualTo(2)
            nanos += Duration.ofSeconds(5).toNanos()
            assertThat(provider.get(deadline()).generation).isGreaterThan(second.generation)
            assertThat(count.get()).isEqualTo(3)
        }
    }

    @Test
    fun `caller expiry does not prevent late valid issuance from populating cache`() {
        val started = CountDownLatch(1)
        val issuance = CompletableFuture<AirflowIssuedToken>()
        val provider =
            AirflowAccessTokenProvider({
                started.countDown()
                issuance
            }, clock) { nanos }
        val callers = Executors.newSingleThreadExecutor()
        try {
            val owner = callers.submit<AirflowAccessToken> { provider.get(AirflowRequestDeadline.after(Duration.ofSeconds(3)) { nanos }) }
            assertThat(started.await(1, TimeUnit.SECONDS)).isTrue()
            nanos = Duration.ofSeconds(3).toNanos()
            issuance.complete(token("late"))
            assertThrows<java.util.concurrent.ExecutionException> { owner.get(1, TimeUnit.SECONDS) }
            assertThat(provider.get().value).isEqualTo("late")
            provider.close()
            assertThrows<AirflowAuthException> { provider.get(deadline()) }
        } finally {
            provider.close()
            callers.shutdownNow()
        }
    }

    @Test
    fun `failed issue shares sanitized classification and models redact secrets`() {
        val count = AtomicInteger()
        AirflowAccessTokenProvider({
            count.incrementAndGet()
            CompletableFuture.failedFuture(IllegalStateException("SECRET_SENTINEL", IllegalArgumentException("SECRET_SENTINEL")))
        }, clock) { nanos }.use { provider ->
            repeat(2) {
                val failure = assertThrows<AirflowAuthException> { provider.get(deadline()) }
                assertThat(failure.failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
                assertThat(failure.cause).isNull()
                assertThat(failure.suppressed).isEmpty()
                assertThat(failure.stackTraceToString()).doesNotContain("SECRET_SENTINEL")
            }
            assertThat(count.get()).isEqualTo(1)
            assertThat(AirflowAccessToken(1, token("SECRET_SENTINEL")).toString()).doesNotContain("SECRET_SENTINEL")
        }
    }

    @Test
    fun `closing provider cancels owned issuance and releases pending caller`() {
        val started = CountDownLatch(1)
        val issuance = CompletableFuture<AirflowIssuedToken>()
        val provider =
            AirflowAccessTokenProvider(
                issue = {
                    started.countDown()
                    issuance
                },
                clock = clock,
            )
        val callers = Executors.newSingleThreadExecutor()
        try {
            val waiting = callers.submit<AirflowAuthFailure> { assertThrows<AirflowAuthException> { provider.get(deadline()) }.failure }
            assertThat(started.await(1, TimeUnit.SECONDS)).isTrue()
            provider.close()
            assertThat(waiting.get(1, TimeUnit.SECONDS)).isEqualTo(AirflowAuthFailure.TRANSIENT)
            assertThat(issuance.isCancelled).isTrue()
            assertThat(issuance.complete(token("late"))).isFalse()
            assertThrows<AirflowAuthException> { provider.get(deadline()) }
        } finally {
            provider.close()
            callers.shutdownNow()
        }
    }

    @Test
    fun get_blockedIssuer_doesNotHoldMonitorWhileShortWaiterTimesOut() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val count = AtomicInteger()
        val callers = Executors.newSingleThreadExecutor()
        AirflowAccessTokenProvider({
            count.incrementAndGet()
            started.countDown()
            check(release.await(2, TimeUnit.SECONDS))
            CompletableFuture.completedFuture(token("shared"))
        }, clock).use { provider ->
            try {
                val owner = callers.submit<AirflowAccessToken> { provider.get(deadline()) }
                assertThat(started.await(1, TimeUnit.SECONDS)).isTrue()
                val start = System.nanoTime()
                val error = assertThrows<AirflowAuthException> { provider.get(AirflowRequestDeadline.after(Duration.ofMillis(50))) }
                assertThat(error.failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(500))
                release.countDown()
                assertThat(owner.get(1, TimeUnit.SECONDS).value).isEqualTo("shared")
                assertThat(count.get()).isEqualTo(1)
            } finally {
                release.countDown()
                callers.shutdownNow()
            }
        }
    }

    @Test
    fun get_interruptedWaiter_preservesInterruptAndDoesNotCancelOwner() {
        val started = CountDownLatch(1)
        val issuance = CompletableFuture<AirflowIssuedToken>()
        val callers = Executors.newFixedThreadPool(2)
        AirflowAccessTokenProvider({
            started.countDown()
            issuance
        }, clock).use { provider ->
            try {
                val owner = callers.submit<AirflowAccessToken> { provider.get(deadline()) }
                assertThat(started.await(1, TimeUnit.SECONDS)).isTrue()
                val waiter =
                    callers.submit<Boolean> {
                        Thread.currentThread().interrupt()
                        try {
                            assertThat(assertThrows<AirflowAuthException> { provider.get(deadline()) }.failure)
                                .isEqualTo(AirflowAuthFailure.TRANSIENT)
                            Thread.currentThread().isInterrupted
                        } finally {
                            Thread.interrupted()
                        }
                    }
                assertThat(waiter.get(1, TimeUnit.SECONDS)).isTrue()
                assertThat(issuance.isCancelled).isFalse()
                issuance.complete(token("owner-token"))
                assertThat(owner.get(1, TimeUnit.SECONDS).value).isEqualTo("owner-token")
            } finally {
                callers.shutdownNow()
            }
        }
    }

    @Test
    fun get_concurrentRejectedIssuance_sharesFailureUntilExactMonotonicBoundary() {
        val started = CountDownLatch(1)
        val joined = CountDownLatch(5)
        val issuance = CompletableFuture<AirflowIssuedToken>()
        val count = AtomicInteger()
        val callers = Executors.newFixedThreadPool(6)
        AirflowAccessTokenProvider({
            if (count.incrementAndGet() == 1) {
                started.countDown()
                issuance
            } else {
                CompletableFuture.completedFuture(token("recovered"))
            }
        }, clock) { nanos }.use { provider ->
            try {
                val owner = callers.submit<AirflowAuthFailure> { assertThrows<AirflowAuthException> { provider.get(deadline()) }.failure }
                assertThat(started.await(1, TimeUnit.SECONDS)).isTrue()
                val waiters =
                    (1..5).map {
                        callers.submit<AirflowAuthFailure> {
                            joined.countDown()
                            assertThrows<AirflowAuthException> { provider.get(deadline()) }.failure
                        }
                    }
                assertThat(joined.await(1, TimeUnit.SECONDS)).isTrue()
                issuance.completeExceptionally(AirflowAuthException(AirflowAuthFailure.REJECTED))
                assertThat((waiters + owner).map { it.get(1, TimeUnit.SECONDS) }).containsOnly(AirflowAuthFailure.REJECTED)
                now = now.plusSeconds(86400)
                nanos = Duration.ofSeconds(5).toNanos() - 1
                assertThat(assertThrows<AirflowAuthException> { provider.get(deadline()) }.failure).isEqualTo(AirflowAuthFailure.REJECTED)
                assertThat(count.get()).isEqualTo(1)
                nanos += 1
                assertThat(provider.get(deadline()).value).isEqualTo("recovered")
                assertThat(count.get()).isEqualTo(2)
            } finally {
                callers.shutdownNow()
            }
        }
    }

    @Test
    fun `short first caller expires while later waiter receives the same issuance`() {
        val started = CountDownLatch(1)
        val issuance = CompletableFuture<AirflowIssuedToken>()
        val count = AtomicInteger()
        val callers = Executors.newFixedThreadPool(2)
        AirflowAccessTokenProvider({
            count.incrementAndGet()
            started.countDown()
            issuance
        }, clock).use { provider ->
            try {
                val owner =
                    callers.submit<AirflowAuthFailure> {
                        assertThrows<AirflowAuthException> { provider.get(AirflowRequestDeadline.after(Duration.ofMillis(100))) }.failure
                    }
                assertThat(started.await(1, TimeUnit.SECONDS)).isTrue()
                val waiter = callers.submit<AirflowAccessToken> { provider.get() }
                assertThat(owner.get(1, TimeUnit.SECONDS)).isEqualTo(AirflowAuthFailure.TRANSIENT)
                assertThat(issuance.isCancelled).isFalse()
                issuance.complete(token("shared"))
                assertThat(waiter.get(1, TimeUnit.SECONDS).value).isEqualTo("shared")
                assertThat(provider.get()).isSameAs(waiter.get())
                assertThat(count.get()).isEqualTo(1)
            } finally {
                callers.shutdownNow()
            }
        }
    }

    @Test
    fun `expired issued token cannot populate cache`() {
        AirflowAccessTokenProvider({ CompletableFuture.completedFuture(AirflowIssuedToken("expired", now)) }, clock).use { provider ->
            assertThat(assertThrows<AirflowAuthException> { provider.get() }.failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
            assertThrows<AirflowAuthException> { provider.get() }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `caller expiring while waiting for monitor starts no issuance or failure suppression`(warmCache: Boolean) {
        val time = AtomicLong()
        val reads = AtomicInteger()
        val firstCheck = CountDownLatch(1)
        val calls = AtomicInteger()
        val deadline =
            AirflowRequestDeadline.after(Duration.ofSeconds(1)) {
                val sampled = time.get()
                if (reads.incrementAndGet() == 2) firstCheck.countDown()
                sampled
            }
        AirflowAccessTokenProvider({
            calls.incrementAndGet()
            CompletableFuture.completedFuture(token("fresh"))
        }, clock).use { provider ->
            val cached = if (warmCache) provider.get() else null
            val callers = Executors.newSingleThreadExecutor()
            try {
                val waiting =
                    synchronized(ReflectionTestUtils.getField(provider, "monitor")!!) {
                        val future =
                            callers.submit<AirflowAuthFailure> {
                                assertThrows<AirflowAuthException> {
                                    provider.get(
                                        deadline,
                                    )
                                }.failure
                            }
                        assertThat(firstCheck.await(1, TimeUnit.SECONDS)).isTrue()
                        time.set(Duration.ofSeconds(1).toNanos())
                        future
                    }
                assertThat(waiting.get(1, TimeUnit.SECONDS)).isEqualTo(AirflowAuthFailure.TRANSIENT)
                assertThat(calls.get()).isEqualTo(if (warmCache) 1 else 0)
                val next = provider.get()
                assertThat(next.value).isEqualTo("fresh")
                if (warmCache) assertThat(next).isSameAs(cached)
                assertThat(calls.get()).isEqualTo(1)
            } finally {
                callers.shutdownNow()
            }
        }
    }

    @Test
    fun get_lateFailureAfterAllWaitersLeave_suppressesForFiveSecondsFromCompletion() {
        val issuance = CompletableFuture<AirflowIssuedToken>()
        val calls = AtomicInteger()
        AirflowAccessTokenProvider({
            if (calls.incrementAndGet() == 1) issuance else CompletableFuture.completedFuture(token("recovered"))
        }, clock) { nanos }.use { provider ->
            val timedOut = assertThrows<AirflowAuthException> { provider.get(AirflowRequestDeadline.after(Duration.ofMillis(20))) }
            assertThat(timedOut.failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
            assertThat(issuance.isCancelled).isFalse()
            assertThat(calls.get()).isEqualTo(1)
            nanos = Duration.ofSeconds(4).toNanos()
            issuance.completeExceptionally(AirflowAuthException(AirflowAuthFailure.TRANSIENT))
            now = now.plusSeconds(86400)
            nanos = Duration.ofSeconds(9).toNanos() - 1
            assertThat(assertThrows<AirflowAuthException> { provider.get() }.failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
            assertThat(calls.get()).isEqualTo(1)
            nanos += 1
            assertThat(provider.get().value).isEqualTo("recovered")
            assertThat(calls.get()).isEqualTo(2)
        }
    }

    @Test
    fun `close during issuer registration cancels the late handle and never caches it`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val issuance = CompletableFuture<AirflowIssuedToken>()
        AirflowAccessTokenProvider({
            started.countDown()
            check(release.await(2, TimeUnit.SECONDS))
            issuance
        }, clock).use { provider ->
            val callers = Executors.newSingleThreadExecutor()
            try {
                val waiting = callers.submit<AirflowAuthFailure> { assertThrows<AirflowAuthException> { provider.get() }.failure }
                assertThat(started.await(1, TimeUnit.SECONDS)).isTrue()
                provider.close()
                release.countDown()
                assertThat(waiting.get(1, TimeUnit.SECONDS)).isEqualTo(AirflowAuthFailure.TRANSIENT)
                assertThat(issuance.isCancelled).isTrue()
                assertThat(issuance.complete(token("late"))).isFalse()
                assertThat(ReflectionTestUtils.getField(provider, "cached")).isNull()
                assertThrows<AirflowAuthException> { provider.get() }
            } finally {
                release.countDown()
                callers.shutdownNow()
            }
        }
    }

    private fun deadline() = AirflowRequestDeadline.after(Duration.ofSeconds(3))

    private fun token(value: String) = AirflowIssuedToken(value, now.plusSeconds(100))
}
