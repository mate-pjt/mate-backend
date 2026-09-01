package kr.co.mate.mate_api.adapter.input.postgres.notification

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kr.co.mate.mate_api.application.port.input.notificationrealtime.AccountNotificationRealtimeSignalUseCase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import java.sql.Connection
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

class PostgresAccountNotificationChangeListenerLifecycleTest {
    @Test
    fun `stop during bounded connection acquisition closes a late connection and leaves no worker`() {
        val acquisitionStarted = CountDownLatch(1)
        val connection = mock(Connection::class.java)
        val factory = BoundedConnectionFactory(acquisitionStarted, connection)
        val listener =
            PostgresAccountNotificationChangeListener(
                factory,
                object : AccountNotificationRealtimeSignalUseCase {
                    override fun signalChanged(accountId: Long) = Unit
                },
                AccountNotificationRealtimeMetrics(SimpleMeterRegistry()),
                AccountNotificationRealtimeHealthIndicator(),
            )
        listener.start()
        assertThat(acquisitionStarted.await(1, TimeUnit.SECONDS)).isTrue()

        val stopStarted = System.nanoTime()
        listener.stop()
        val stopElapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stopStarted)

        assertThat(factory.completedByOwnTimeout.get()).isTrue()
        assertThat(stopElapsedMillis).isLessThan(factory.acquisitionTimeout.toMillis() + STOP_COMPLETION_MARGIN_MILLIS)
        assertThat(listener.isRunning()).isFalse()
        assertThat(listener.hasLiveWorker()).isFalse()
        verify(connection).close()
    }

    /** interrupt를 무시하되 자체 acquisition timeout에 도달하면 connection을 반환하는 pgjdbc 경계를 재현한다. */
    private class BoundedConnectionFactory(
        private val acquisitionStarted: CountDownLatch,
        private val connection: Connection,
    ) : AccountNotificationPostgresConnectionFactory {
        override val acquisitionTimeout: Duration = Duration.ofMillis(300)
        val completedByOwnTimeout = AtomicBoolean(false)

        override fun open(): Connection {
            val deadline = System.nanoTime() + acquisitionTimeout.toNanos()
            acquisitionStarted.countDown()
            while (System.nanoTime() < deadline) {
                LockSupport.parkNanos(deadline - System.nanoTime())
                Thread.interrupted()
            }
            completedByOwnTimeout.set(true)
            return connection
        }
    }

    private companion object {
        const val STOP_COMPLETION_MARGIN_MILLIS = 500L
    }
}
