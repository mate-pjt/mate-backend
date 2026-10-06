package kr.co.mate.mate_api.adapter.out.airflow

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchWork
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchOutcome
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** 반환 시간과 별개로 실제 HTTP peer가 연결 종료를 관찰해야 통과한다. */
class AirflowTransportCancellationTest {
    private val clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)

    @Test
    fun issue_stalledBody_closesPeerAtThreeSecondLimit() {
        DisconnectProbe(201).use { peer ->
            AirflowTokenClient(peer.properties(), clock).use { client ->
                val started = System.nanoTime()
                val issued = client.issue(AirflowRequestDeadline.after(Duration.ofSeconds(15)))
                assertThat(peer.headersSent.await(2, TimeUnit.SECONDS)).isTrue()
                val error = assertThrows<ExecutionException> { issued.get(4, TimeUnit.SECONDS) }
                assertThat((error.cause as AirflowAuthException).failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
                peer.assertDisconnected()
                assertThat(Duration.ofNanos(System.nanoTime() - started)).isBetween(Duration.ofSeconds(2), Duration.ofSeconds(5))
            }
        }
    }

    @Test
    fun issue_oversizedUnfinishedBody_closesPeerWithoutWaitingForEnd() {
        DisconnectProbe(201, initialBytes = 16385).use { peer ->
            AirflowTokenClient(peer.properties(), clock).use { client ->
                val error =
                    assertThrows<ExecutionException> {
                        client.issue(AirflowRequestDeadline.after(Duration.ofSeconds(3))).get(2, TimeUnit.SECONDS)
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
                val issued = client.issue(AirflowRequestDeadline.after(Duration.ofSeconds(3)))
                assertThat(peer.headersSent.await(2, TimeUnit.SECONDS)).isTrue()
                client.close()
                assertThat(issued.isCancelled).isTrue()
                peer.assertDisconnected()
                val error =
                    assertThrows<ExecutionException> {
                        client.issue(AirflowRequestDeadline.after(Duration.ofSeconds(3))).get(1, TimeUnit.SECONDS)
                    }
                assertThat((error.cause as AirflowAuthException).failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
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
                    output.write(
                        "HTTP/1.1 $status Response\r\nContent-Length: 1000000\r\nContent-Type: application/json\r\n\r\n".toByteArray(),
                    )
                    output.write(ByteArray(initialBytes) { 'x'.code.toByte() })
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
                        input.read() == -1
                    } catch (_: SocketException) {
                        true
                    } finally {
                        pulse?.cancel(false)
                    }
                }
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
