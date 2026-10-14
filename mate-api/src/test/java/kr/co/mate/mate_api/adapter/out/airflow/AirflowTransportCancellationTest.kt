package kr.co.mate.mate_api.adapter.out.airflow

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchWork
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchOutcome
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.test.util.ReflectionTestUtils
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** 반환 시간과 별개로 실제 HTTP peer가 연결 종료를 관찰해야 통과한다. */
class AirflowTransportCancellationTest {
    private val clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)

    @Test
    fun issue_stalledBody_closesPeerAtConfiguredReadTimeout() {
        DisconnectProbe(201).use { peer ->
            AirflowTokenClient(peer.properties(), clock).use { client ->
                val started = System.nanoTime()
                val issued = client.issue()
                assertThat(peer.headersSent.await(2, TimeUnit.SECONDS)).isTrue()
                val error = assertThrows<ExecutionException> { issued.get(4, TimeUnit.SECONDS) }
                assertThat((error.cause as AirflowAuthException).failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
                peer.assertDisconnected()
                assertThat(Duration.ofNanos(System.nanoTime() - started)).isBetween(Duration.ofMillis(800), Duration.ofSeconds(3))
            }
        }
    }

    @Test
    fun issue_oversizedUnfinishedBody_closesPeerWithoutWaitingForEnd() {
        DisconnectProbe(201, initialBytes = 16385).use { peer ->
            AirflowTokenClient(peer.properties(), clock).use { client ->
                val error =
                    assertThrows<ExecutionException> {
                        client.issue().get(2, TimeUnit.SECONDS)
                    }
                assertThat((error.cause as AirflowAuthException).failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
                peer.assertDisconnected()
            }
        }
    }

    @Test
    fun close_activeTokenBody_cancelsFutureAndPeerAndRefusesLaterIO() {
        DisconnectProbe(201).use { peer ->
            AirflowTokenClient(peer.properties(), clock).use { client ->
                val issued = client.issue()
                assertThat(peer.headersSent.await(2, TimeUnit.SECONDS)).isTrue()
                client.close()
                assertThat(issued.isCancelled).isTrue()
                peer.assertDisconnected()
                val error =
                    assertThrows<ExecutionException> {
                        client.issue().get(1, TimeUnit.SECONDS)
                    }
                assertThat((error.cause as AirflowAuthException).failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
            }
        }
    }

    @Test
    fun issue_headerAndBodyStalls_closePeerAtDifferentConfiguredTimeouts() {
        listOf(200L, 500L).forEach { millis ->
            listOf(false to 0, true to 0, true to 1).forEach { (headers, initial) ->
                DisconnectProbe(201, initialBytes = initial, sendHeaders = headers).use { peer ->
                    AirflowTokenClient(peer.properties().copy(readTimeout = Duration.ofMillis(millis)), clock).use { client ->
                        val started = System.nanoTime()
                        val issued = client.issue()
                        assertThat(peer.headersSent.await(2, TimeUnit.SECONDS)).isTrue()
                        val error = assertThrows<ExecutionException> { issued.get(2, TimeUnit.SECONDS) }
                        assertThat((error.cause as AirflowAuthException).failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
                        peer.assertDisconnected()
                        assertThat(Duration.ofNanos(System.nanoTime() - started))
                            .isBetween(Duration.ofMillis(millis - 40), Duration.ofMillis(millis + 700))
                    }
                }
            }
        }
    }

    @Test
    fun issue_failureStatus_closesUnfinishedBodyWithoutWaitingForReadTimeout() {
        listOf(401 to AirflowAuthFailure.REJECTED, 503 to AirflowAuthFailure.TRANSIENT).forEach { (status, failure) ->
            DisconnectProbe(status, initialBytes = 0).use { peer ->
                AirflowTokenClient(peer.properties().copy(readTimeout = Duration.ofSeconds(10)), clock).use { client ->
                    val started = System.nanoTime()
                    val error = assertThrows<ExecutionException> { client.issue().get(1, TimeUnit.SECONDS) }
                    assertThat((error.cause as AirflowAuthException).failure).isEqualTo(failure)
                    peer.assertDisconnected()
                    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2))
                }
            }
        }
    }

    @Test
    fun issue_tlsHandshakeStall_usesConnectTimeoutAndClosesPeer() {
        DisconnectProbe(201, tlsHandshake = true).use { peer ->
            val properties =
                peer.properties().copy(
                    baseUrl = peer.properties().baseUrl.replace("http:", "https:"),
                    connectTimeout = Duration.ofMillis(250),
                    readTimeout = Duration.ofSeconds(5),
                )
            AirflowTokenClient(properties, clock).use { client ->
                val started = System.nanoTime()
                val issued = client.issue()
                assertThat(peer.headersSent.await(2, TimeUnit.SECONDS)).isTrue()
                val error = assertThrows<ExecutionException> { issued.get(2, TimeUnit.SECONDS) }
                assertThat((error.cause as AirflowAuthException).failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
                peer.assertDisconnected()
                assertThat(Duration.ofNanos(System.nanoTime() - started)).isBetween(Duration.ofMillis(200), Duration.ofSeconds(2))
            }
        }
    }

    @Test
    fun cancel_activeIssue_closesSocketAndWorker() {
        DisconnectProbe(201).use { peer ->
            AirflowTokenClient(peer.properties().copy(readTimeout = Duration.ofSeconds(10)), clock).use { client ->
                val issued = client.issue()
                assertThat(peer.headersSent.await(2, TimeUnit.SECONDS)).isTrue()
                assertThat(issued.cancel(true)).isTrue()
                peer.assertDisconnected()
                assertThat(issued.isCancelled).isTrue()
                assertStopped(client)
            }
        }
    }

    @Test
    fun close_provider_releasesWaitingCallerAndActualSocket() {
        DisconnectProbe(201).use { peer ->
            AirflowTokenClient(peer.properties().copy(readTimeout = Duration.ofSeconds(10)), clock).use { client ->
                AirflowAccessTokenProvider(client, clock).use { provider ->
                    val callers = Executors.newSingleThreadExecutor()
                    try {
                        val waiting = callers.submit<AirflowAuthFailure> { assertThrows<AirflowAuthException> { provider.get() }.failure }
                        assertThat(peer.headersSent.await(2, TimeUnit.SECONDS)).isTrue()
                        provider.close()
                        assertThat(waiting.get(1, TimeUnit.SECONDS)).isEqualTo(AirflowAuthFailure.TRANSIENT)
                        peer.assertDisconnected()
                        assertStopped(client)
                    } finally {
                        callers.shutdownNow()
                    }
                }
            }
        }
    }

    @Test
    fun close_springContext_closesActivePeerAndOwnedWorkers() {
        DisconnectProbe(201).use { peer ->
            AnnotationConfigApplicationContext().use { context ->
                context.registerBean(
                    AirflowProperties::class.java,
                    java.util.function.Supplier {
                        peer.properties().copy(readTimeout = Duration.ofSeconds(10))
                    },
                )
                context.registerBean(Clock::class.java, java.util.function.Supplier { clock })
                context.register(AirflowTokenClient::class.java, AirflowAccessTokenProvider::class.java)
                context.refresh()
                val client = context.getBean(AirflowTokenClient::class.java)
                val issued = client.issue()
                assertThat(peer.headersSent.await(2, TimeUnit.SECONDS)).isTrue()
                context.close()
                peer.assertDisconnected()
                assertThat(issued.isCancelled).isTrue()
                assertStopped(client)
            }
        }
    }

    private fun assertStopped(client: AirflowTokenClient) {
        val workers = ReflectionTestUtils.getField(client, "workers") as ExecutorService
        // 추가 interrupt 없이 종료를 기다려 cancel/provider close 자체가 worker를 해제했는지 확인한다.
        workers.shutdown()
        assertThat(workers.awaitTermination(2, TimeUnit.SECONDS)).isTrue()
        assertThat(ReflectionTestUtils.getField(client, "requests") as Set<*>).isEmpty()
        client.close()
    }

    @ParameterizedTest
    @CsvSource("false,false", "false,true", "true,false", "true,true")
    fun cancelOrClose_beforeResponseBody_stopsPeerAndWorker(
        tls: Boolean,
        closeClient: Boolean,
    ) {
        DisconnectProbe(201, sendHeaders = false, tlsHandshake = tls).use { peer ->
            val properties =
                peer.properties().copy(
                    baseUrl = if (tls) peer.properties().baseUrl.replace("http:", "https:") else peer.properties().baseUrl,
                    connectTimeout = Duration.ofSeconds(10),
                    readTimeout = Duration.ofSeconds(10),
                )
            AirflowTokenClient(properties, clock).use { client ->
                val issued = client.issue()
                assertThat(peer.headersSent.await(2, TimeUnit.SECONDS)).isTrue()
                if (closeClient) client.close() else assertThat(issued.cancel(true)).isTrue()
                assertThat(issued.isCancelled).isTrue()
                peer.assertDisconnected()
                assertStopped(client)
            }
        }
    }

    @Test
    fun execute_idleBody_closesPeerAtTenSeconds() {
        assertRangeDisconnect(initialBytes = 1, trickle = false, minimum = 9, maximum = 13)
    }

    @Test
    fun execute_continuousBody_closesPeerAtTotalDeadline() {
        assertRangeDisconnect(initialBytes = 1, trickle = true, minimum = 14, maximum = 18)
    }

    @Test
    fun execute_oversizedUnfinishedBody_closesPeerImmediately() {
        assertRangeDisconnect(initialBytes = 262145, trickle = false, minimum = 0, maximum = 3)
    }

    private fun assertRangeDisconnect(
        initialBytes: Int,
        trickle: Boolean,
        minimum: Long,
        maximum: Long,
    ) {
        DisconnectProbe(200, initialBytes, trickle).use { peer ->
            AirflowAccessTokenProvider({ CompletableFuture.completedFuture(AirflowIssuedToken("synthetic-token", Instant.MAX)) }, clock)
                .use { tokens ->
                    val client = AirflowRangeCollectionClient(peer.properties(), tokens)
                    try {
                        val work =
                            NaraRangeDispatchWork(
                                1,
                                2,
                                3,
                                "mate_range_attempt_3",
                                UUID.randomUUID(),
                                NaraRangeDispatchAction.GET,
                                Instant.MAX,
                            )
                        val started = System.nanoTime()
                        assertThat(client.execute(work)).isEqualTo(NaraRangeDispatchOutcome.UNKNOWN)
                        peer.assertDisconnected()
                        assertThat(Duration.ofNanos(System.nanoTime() - started))
                            .isBetween(Duration.ofSeconds(minimum), Duration.ofSeconds(maximum))
                    } finally {
                        client.close()
                    }
                }
        }
    }

    /** 큰 Content-Length 중 일부만 전송하고 EOF/reset을 기다려 실제 취소를 관찰한다. */
    private class DisconnectProbe(
        status: Int,
        initialBytes: Int = 1,
        trickle: Boolean = false,
        sendHeaders: Boolean = true,
        tlsHandshake: Boolean = false,
    ) : AutoCloseable {
        private val listener = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        private val executor = Executors.newSingleThreadExecutor()
        private val writer = Executors.newSingleThreadScheduledExecutor()
        private val accepted = AtomicReference<Socket?>()
        val headersSent = CountDownLatch(1)
        private val disconnected =
            executor.submit<Boolean> {
                listener.accept().use { socket ->
                    accepted.set(socket)
                    socket.soTimeout = 22000
                    val input = socket.getInputStream().buffered()
                    if (tlsHandshake) {
                        check(input.read() == 22) // TLS ClientHello record만 받고 handshake 응답은 보내지 않는다.
                        headersSent.countDown()
                        return@submit awaitDisconnect(input)
                    }
                    val header = StringBuilder()
                    while (!header.endsWith("\r\n\r\n")) {
                        val next = input.read()
                        check(next >= 0)
                        header.append(next.toChar())
                    }
                    val length =
                        Regex("(?im)^Content-Length: (\\d+)")
                            .find(header)
                            ?.groupValues
                            ?.get(1)
                            ?.toInt() ?: 0
                    check(input.readNBytes(length).size == length)
                    val output = socket.getOutputStream()
                    if (sendHeaders) {
                        output.write(
                            "HTTP/1.1 $status Response\r\nContent-Length: 1000000\r\nContent-Type: application/json\r\n\r\n".toByteArray(),
                        )
                    }
                    if (sendHeaders) output.write(ByteArray(initialBytes) { 'x'.code.toByte() })
                    output.flush()
                    headersSent.countDown()
                    val pulse =
                        if (trickle) {
                            writer.scheduleAtFixedRate({
                                runCatching {
                                    output.write('x'.code)
                                    output.flush()
                                }
                            }, 250, 250, TimeUnit.MILLISECONDS)
                        } else {
                            null
                        }
                    try {
                        awaitDisconnect(input)
                    } finally {
                        pulse?.cancel(false)
                    }
                }
            }

        private fun awaitDisconnect(input: InputStream): Boolean =
            try {
                while (input.read() != -1) { /* TLS 잔여 ClientHello bytes도 소진한 뒤 peer 종료를 확인한다. */ }
                true
            } catch (_: SocketException) {
                true
            }

        fun properties() =
            AirflowProperties(
                baseUrl = "http://127.0.0.1:${listener.localPort}",
                manualDagId = "manual",
                purchaseItemManualDagId = "purchase",
                username = "synthetic-user",
                password = "synthetic-password",
                connectTimeout = Duration.ofSeconds(1),
                readTimeout = Duration.ofSeconds(1),
                retryDelay = 0,
                enabled = true,
            )

        fun assertDisconnected() {
            assertThat(disconnected.get(2, TimeUnit.SECONDS)).isTrue()
        }

        override fun close() {
            listener.close()
            accepted.get()?.close()
            writer.shutdownNow()
            executor.shutdownNow()
        }
    }
}
