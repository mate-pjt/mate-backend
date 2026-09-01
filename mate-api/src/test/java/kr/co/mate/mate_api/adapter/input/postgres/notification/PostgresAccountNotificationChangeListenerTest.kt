package kr.co.mate.mate_api.adapter.input.postgres.notification

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kr.co.mate.mate_api.IsolatedPostgresTestDatabase
import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.application.port.input.notificationrealtime.AccountNotificationRealtimeSignalUseCase
import kr.co.mate.mate_api.global.config.properties.AccountNotificationRealtimeProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.health.contributor.Status
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@Testcontainers
class PostgresAccountNotificationChangeListenerTest {
    private lateinit var database: IsolatedPostgresTestDatabase
    private lateinit var dataSource: DriverManagerDataSource
    private lateinit var jdbc: JdbcTemplate
    private val listeners = mutableListOf<PostgresAccountNotificationChangeListener>()

    @BeforeEach
    fun setUp() {
        database = SharedPostgresTestServers.application.createDatabase()
        dataSource = DriverManagerDataSource(database.jdbcUrl, database.username, database.password)
        jdbc = JdbcTemplate(dataSource)
    }

    @AfterEach
    fun tearDown() {
        listeners.forEach(PostgresAccountNotificationChangeListener::stop)
        database.close()
    }

    @Test
    fun `two independent listeners receive the same committed trigger signal`() {
        val firstSignals = RecordingSignalUseCase()
        val secondSignals = RecordingSignalUseCase()
        val first = startListener(firstSignals)
        val second = startListener(secondSignals)
        awaitListening(first.health)
        awaitListening(second.health)
        val accountId = insertAccount()

        insertNotification(accountId)

        assertThat(firstSignals.take()).isEqualTo(accountId)
        assertThat(secondSignals.take()).isEqualTo(accountId)
    }

    @Test
    fun `terminated connection reconnects and delivers a later valid signal`() {
        val signals = RecordingSignalUseCase()
        val listener = startListener(signals)
        awaitListening(listener.health)

        assertThat(terminateListenerConnections()).isTrue()
        assertThat(
            awaitCondition {
                counter(listener.registry, AccountNotificationRealtimeMetrics.RECONNECT_METRIC) >= 1.0 &&
                    listener.health.health().status == Status.UP
            },
        ).isTrue()

        sendNotification("88")

        assertThat(signals.take()).isEqualTo(88L)
        assertThat(listenerSessionCount()).isEqualTo(1)
    }

    @Test
    fun `malformed payloads are skipped and a later valid payload is delivered`() {
        val signals = RecordingSignalUseCase()
        val listener = startListener(signals)
        awaitListening(listener.health)

        listOf("", " ", "0", "-1", "+1", "01", "9223372036854775808", "not-a-number")
            .forEach(::sendNotification)
        sendNotification("77")

        assertThat(signals.take()).isEqualTo(77L)
        assertThat(signals.poll()).isNull()
        assertThat(counter(listener.registry, AccountNotificationRealtimeMetrics.MALFORMED_METRIC)).isEqualTo(8.0)
        assertThat(counter(listener.registry, AccountNotificationRealtimeMetrics.RECEIVED_METRIC)).isEqualTo(1.0)
    }

    @Test
    fun `delivery failure is isolated and a later valid signal is still delivered`() {
        val signals = FailingOnceSignalUseCase()
        val listener = startListener(signals)
        awaitListening(listener.health)

        sendNotification("71")
        sendNotification("72")

        assertThat(signals.take()).isEqualTo(72L)
        assertThat(counter(listener.registry, AccountNotificationRealtimeMetrics.RECEIVED_METRIC)).isEqualTo(2.0)
        assertThat(counter(listener.registry, AccountNotificationRealtimeMetrics.DELIVERY_FAILURE_METRIC)).isEqualTo(1.0)
        assertThat(listener.health.health().status).isEqualTo(Status.UP)
    }

    @Test
    fun `repeated start keeps one listener session and delivers one copy`() {
        val signals = RecordingSignalUseCase()
        val listener = startListener(signals)
        awaitListening(listener.health)

        listener.listener.start()
        listener.listener.start()
        sendNotification("73")

        assertThat(signals.take()).isEqualTo(73L)
        assertThat(signals.poll(750, TimeUnit.MILLISECONDS)).isNull()
        assertThat(listenerSessionCount()).isEqualTo(1)
    }

    @Test
    fun `stopped listener can restart with one fresh session and deliver later signals`() {
        val signals = RecordingSignalUseCase()
        val listener = startListener(signals)
        awaitListening(listener.health)
        listener.listener.stop()
        assertThat(awaitCondition { listenerSessionCount() == 0 }).isTrue()

        listener.listener.start()
        awaitListening(listener.health)
        sendNotification("74")

        assertThat(signals.take()).isEqualTo(74L)
        assertThat(listenerSessionCount()).isEqualTo(1)
    }

    @Test
    fun `stop closes the session and worker and prevents later delivery`() {
        val signals = RecordingSignalUseCase()
        val listener = startListener(signals)
        awaitListening(listener.health)
        assertThat(listenerSessionCount()).isEqualTo(1)

        listener.listener.stop()

        assertThat(listener.listener.isRunning()).isFalse()
        assertThat(awaitCondition { !listener.listener.hasLiveWorker() && listenerSessionCount() == 0 }).isTrue()
        assertThat(listener.health.health().status).isEqualTo(Status.UNKNOWN)
        assertThat(gauge(listener.registry, AccountNotificationRealtimeMetrics.LISTENING_METRIC)).isZero()

        sendNotification("99")

        assertThat(signals.poll(750, TimeUnit.MILLISECONDS)).isNull()
    }

    private fun startListener(signals: AccountNotificationRealtimeSignalUseCase): ListenerFixture {
        val registry = SimpleMeterRegistry()
        val metrics = AccountNotificationRealtimeMetrics(registry)
        val health = AccountNotificationRealtimeHealthIndicator()
        val listener = PostgresAccountNotificationChangeListener(connectionFactory(), signals, metrics, health)
        listeners += listener
        listener.start()
        return ListenerFixture(listener, health, registry)
    }

    private fun connectionFactory(): AccountNotificationPostgresConnectionFactory =
        PgJdbcAccountNotificationPostgresConnectionFactory(
            object : JdbcConnectionDetails {
                override fun getJdbcUrl(): String = database.jdbcUrl

                override fun getUsername(): String = database.username

                override fun getPassword(): String = database.password
            },
            AccountNotificationRealtimeProperties(),
        )

    private fun awaitListening(health: AccountNotificationRealtimeHealthIndicator) {
        assertThat(awaitCondition { health.health().status == Status.UP }).isTrue()
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "listener-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertNotification(accountId: Long) {
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) " +
                "VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',1,?,CURRENT_TIMESTAMP)",
            accountId,
            "listener:${UUID.randomUUID()}",
        )
    }

    private fun sendNotification(payload: String) {
        dataSource.connection.use { connection ->
            connection.prepareStatement("SELECT pg_notify(?, ?)").use { statement ->
                statement.setString(1, CHANNEL)
                statement.setString(2, payload)
                statement.execute()
            }
        }
    }

    private fun terminateListenerConnections(): Boolean =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT COALESCE(bool_or(pg_terminate_backend(pid)), FALSE) " +
                    "FROM pg_stat_activity WHERE application_name=? AND datname=current_database() AND pid <> pg_backend_pid()",
                Boolean::class.java,
                APPLICATION_NAME,
            ),
        )

    private fun listenerSessionCount(): Int =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE application_name=? AND datname=current_database()",
                Int::class.java,
                APPLICATION_NAME,
            ),
        )

    private fun awaitCondition(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(25)
        }
        return condition()
    }

    private fun counter(
        registry: SimpleMeterRegistry,
        name: String,
    ): Double = registry.get(name).counter().count()

    private fun gauge(
        registry: SimpleMeterRegistry,
        name: String,
    ): Double = registry.get(name).gauge().value()

    private class RecordingSignalUseCase : AccountNotificationRealtimeSignalUseCase {
        private val signals = LinkedBlockingQueue<Long>()

        override fun signalChanged(accountId: Long) {
            signals.add(accountId)
        }

        fun take(): Long? = signals.poll(5, TimeUnit.SECONDS)

        fun poll(): Long? = signals.poll()

        fun poll(
            timeout: Long,
            unit: TimeUnit,
        ): Long? = signals.poll(timeout, unit)
    }

    private class FailingOnceSignalUseCase : AccountNotificationRealtimeSignalUseCase {
        private val failNext = AtomicBoolean(true)
        private val signals = LinkedBlockingQueue<Long>()

        override fun signalChanged(accountId: Long) {
            if (failNext.compareAndSet(true, false)) throw IllegalStateException("expected delivery failure")
            signals.add(accountId)
        }

        fun take(): Long? = signals.poll(5, TimeUnit.SECONDS)
    }

    private data class ListenerFixture(
        val listener: PostgresAccountNotificationChangeListener,
        val health: AccountNotificationRealtimeHealthIndicator,
        val registry: SimpleMeterRegistry,
    )

    private companion object {
        const val CHANNEL = "mate_account_notification_changed"
        const val APPLICATION_NAME = "mate-notification-realtime-listener"
    }
}
