package kr.co.mate.mate_api.adapter.input.postgres.notification

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kr.co.mate.mate_api.IsolatedPostgresTestDatabase
import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.adapter.out.websocket.notification.AccountNotificationRealtimeWebSocketAdapter
import kr.co.mate.mate_api.application.service.notificationrealtime.AccountNotificationRealtimeSignalService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.health.contributor.Status
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.messaging.Message
import org.springframework.messaging.converter.JacksonJsonMessageConverter
import org.springframework.messaging.simp.SimpMessageHeaderAccessor
import org.springframework.messaging.simp.SimpMessageType
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler
import org.springframework.messaging.simp.user.DefaultUserDestinationResolver
import org.springframework.messaging.simp.user.SimpSession
import org.springframework.messaging.simp.user.SimpSubscription
import org.springframework.messaging.simp.user.SimpSubscriptionMatcher
import org.springframework.messaging.simp.user.SimpUser
import org.springframework.messaging.simp.user.SimpUserRegistry
import org.springframework.messaging.simp.user.UserDestinationMessageHandler
import org.springframework.messaging.support.ExecutorSubscribableChannel
import org.springframework.messaging.support.MessageBuilder
import org.testcontainers.junit.jupiter.Testcontainers
import java.security.Principal
import java.sql.Connection
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 실제 PostgreSQL trigger부터 두 application 인스턴스의 LISTEN과 로컬 Spring STOMP 전달까지 연결한다.
 *
 * HTTP WebSocket handshake와 CONNECT token 검증은 별도 보안 테스트가 소유한다. 이 테스트는 인증을 마친 Principal로 실제 Spring
 * CONNECT·SUBSCRIBE message를 보내 user destination 변환, subscription 등록, Simple Broker 전달과 JSON 직렬화를 검증한다.
 */
@Testcontainers
class AccountNotificationRealtimeE2eTest {
    private lateinit var database: IsolatedPostgresTestDatabase
    private lateinit var writerDataSource: DriverManagerDataSource
    private lateinit var writer: JdbcTemplate
    private val pipelines = mutableListOf<LocalApplicationPipeline>()

    @BeforeEach
    fun setUp() {
        database = SharedPostgresTestServers.application.createDatabase()
        writerDataSource = DriverManagerDataSource(database.jdbcUrl, database.username, database.password)
        writer = JdbcTemplate(writerDataSource)
    }

    @AfterEach
    fun tearDown() {
        pipelines.asReversed().forEach(LocalApplicationPipeline::close)
        database.close()
    }

    @Test
    fun `committed database change reaches both local brokers rollback stays silent and a terminated listener recovers`() {
        val accountId = insertAccount("realtime-e2e")
        val otherAccountId = insertAccount("realtime-e2e-other")
        val first = startPipeline(mapOf(accountId to "first-main", otherAccountId to "first-other"))
        val second = startPipeline(mapOf(accountId to "second-main"))
        awaitListening(first)
        awaitListening(second)

        insertNotification(accountId, "committed:first")

        assertThat(first.takePayload(accountId)).isEqualTo(EXPECTED_PAYLOAD)
        assertThat(second.takePayload(accountId)).isEqualTo(EXPECTED_PAYLOAD)
        assertThat(first.pollPayload(otherAccountId, QUIET_TIMEOUT_MILLIS)).isNull()

        insertNotificationAndRollback(accountId, "rolled-back")

        assertThat(first.pollPayload(accountId, QUIET_TIMEOUT_MILLIS)).isNull()
        assertThat(second.pollPayload(accountId, QUIET_TIMEOUT_MILLIS)).isNull()

        val terminatedPid = first.listenerConnectionFactory.currentBackendPid()
        assertThat(terminateBackend(terminatedPid)).isTrue()
        assertThat(
            awaitCondition {
                first.listenerConnectionFactory.currentBackendPid() != terminatedPid &&
                    first.health.health().status == Status.UP
            },
        ).isTrue()

        insertNotification(accountId, "committed:after-recovery")

        assertThat(first.takePayload(accountId)).isEqualTo(EXPECTED_PAYLOAD)
        assertThat(second.takePayload(accountId)).isEqualTo(EXPECTED_PAYLOAD)
        assertThat(first.pollPayload(otherAccountId, QUIET_TIMEOUT_MILLIS)).isNull()
    }

    @Test
    fun `bid notice notification inserts use the existing account change signal without exposing their type`() {
        val accountId = insertAccount("realtime-bid-notice")
        val pipeline = startPipeline(mapOf(accountId to "bid-notice-session"))
        awaitListening(pipeline)

        listOf("BID_NOTICE_CORRECTED", "BID_NOTICE_REANNOUNCED", "BID_NOTICE_RESULT_COMPLETED")
            .forEach { type ->
                insertNotification(accountId, "bid-notice:$type", type)
                assertThat(pipeline.takePayload(accountId)).isEqualTo(EXPECTED_PAYLOAD)
                assertThat(
                    writer.queryForObject(
                        "SELECT type FROM account_notifications WHERE account_id=? AND deduplication_key=?",
                        String::class.java,
                        accountId,
                        "bid-notice:$type",
                    ),
                ).isEqualTo(type)
            }
    }

    private fun startPipeline(sessions: Map<Long, String>): LocalApplicationPipeline {
        val listenerConnectionFactory = TrackingConnectionFactory(database.jdbcUrl, database.username, database.password)
        val pipeline = LocalApplicationPipeline(listenerConnectionFactory, sessions)
        pipelines += pipeline
        pipeline.start()
        return pipeline
    }

    private fun awaitListening(pipeline: LocalApplicationPipeline) {
        assertThat(
            awaitCondition {
                pipeline.health.health().status == Status.UP && pipeline.listenerConnectionFactory.currentBackendPid() > 0
            },
        ).isTrue()
    }

    private fun insertAccount(label: String): Long =
        requireNotNull(
            writer.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "$label-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertNotification(
        accountId: Long,
        deduplicationKey: String,
        type: String = "COMPANY_MEMBERSHIP_REQUEST_RECEIVED",
    ) {
        writer.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) " +
                "VALUES (?,?,1,?,CURRENT_TIMESTAMP)",
            accountId,
            type,
            deduplicationKey,
        )
    }

    /** rollback된 행은 V101의 transaction-bound NOTIFY를 확정하지 않아 어느 listener에도 전달되지 않는다. */
    private fun insertNotificationAndRollback(
        accountId: Long,
        deduplicationKey: String,
    ) {
        writerDataSource.connection.use { connection ->
            connection.autoCommit = false
            connection
                .prepareStatement(
                    "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) " +
                        "VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',1,?,CURRENT_TIMESTAMP)",
                ).use { statement ->
                    statement.setLong(1, accountId)
                    statement.setString(2, deduplicationKey)
                    statement.executeUpdate()
                }
            connection.rollback()
        }
    }

    private fun terminateBackend(pid: Int): Boolean =
        requireNotNull(
            writer.queryForObject(
                "SELECT pg_terminate_backend(?)",
                Boolean::class.java,
                pid,
            ),
        )

    private fun awaitCondition(
        timeoutMillis: Long = 8_000,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(25)
        }
        return condition()
    }

    private class LocalApplicationPipeline(
        val listenerConnectionFactory: TrackingConnectionFactory,
        sessionsByAccountId: Map<Long, String>,
    ) {
        private val clientInboundChannel = ExecutorSubscribableChannel()
        private val clientOutboundChannel = ExecutorSubscribableChannel()
        private val brokerChannel = ExecutorSubscribableChannel()
        private val sessionOwners = sessionsByAccountId.entries.associate { (accountId, sessionId) -> sessionId to accountId.toString() }
        private val userRegistry = LocalSimpUserRegistry(sessionOwners)
        private val destinationResolver = DefaultUserDestinationResolver(userRegistry)
        private val userDestinationHandler = UserDestinationMessageHandler(clientInboundChannel, brokerChannel, destinationResolver)
        private val broker = SimpleBrokerMessageHandler(clientInboundChannel, clientOutboundChannel, brokerChannel, listOf("/queue"))
        private val outboundMessages = ConcurrentHashMap<String, LinkedBlockingQueue<Message<*>>>()
        private val registry = SimpleMeterRegistry()
        val health = AccountNotificationRealtimeHealthIndicator()
        private val metrics = AccountNotificationRealtimeMetrics(registry)
        private val messagingTemplate =
            SimpMessagingTemplate(brokerChannel).apply {
                val converter = JacksonJsonMessageConverter()
                converter.serializedPayloadClass = ByteArray::class.java
                messageConverter = converter
            }
        private val websocketAdapter = AccountNotificationRealtimeWebSocketAdapter(messagingTemplate)
        private val signalService = AccountNotificationRealtimeSignalService(websocketAdapter)
        private val listener = PostgresAccountNotificationChangeListener(listenerConnectionFactory, signalService, metrics, health)

        init {
            clientOutboundChannel.subscribe { message ->
                if (SimpMessageHeaderAccessor.getMessageType(message.headers) == SimpMessageType.MESSAGE) {
                    val sessionId = requireNotNull(SimpMessageHeaderAccessor.getSessionId(message.headers))
                    outboundMessages.computeIfAbsent(sessionId) { LinkedBlockingQueue() }.add(message)
                }
            }
        }

        fun start() {
            broker.start()
            userDestinationHandler.start()
            sessionOwners.forEach { (sessionId, accountName) ->
                val principal = Principal { accountName }
                clientInboundChannel.send(message(SimpMessageType.CONNECT, sessionId, principal))
                clientInboundChannel.send(
                    message(
                        SimpMessageType.SUBSCRIBE,
                        sessionId,
                        principal,
                        destination = "/user/queue/notification-changes",
                        subscriptionId = "notification-$sessionId",
                    ),
                )
            }
            listener.start()
        }

        fun takePayload(accountId: Long): String? = pollPayload(accountId, DELIVERY_TIMEOUT_MILLIS)

        fun pollPayload(
            accountId: Long,
            timeoutMillis: Long,
        ): String? {
            val sessionId = requireNotNull(sessionOwners.entries.singleOrNull { it.value == accountId.toString() }?.key)
            val message = outboundMessages.computeIfAbsent(sessionId) { LinkedBlockingQueue() }.poll(timeoutMillis, TimeUnit.MILLISECONDS)
            return when (val payload = message?.payload) {
                is ByteArray -> payload.toString(Charsets.UTF_8)
                null -> null
                else -> payload.toString()
            }
        }

        fun close() {
            listener.stop()
            sessionOwners.forEach { (sessionId, accountName) ->
                clientInboundChannel.send(message(SimpMessageType.DISCONNECT, sessionId, Principal { accountName }))
            }
            userDestinationHandler.stop()
            broker.stop()
            registry.close()
        }

        private fun message(
            type: SimpMessageType,
            sessionId: String,
            principal: Principal,
            destination: String? = null,
            subscriptionId: String? = null,
        ): Message<ByteArray> {
            val headers = SimpMessageHeaderAccessor.create(type)
            headers.sessionId = sessionId
            headers.user = principal
            destination?.let(headers::setDestination)
            subscriptionId?.let(headers::setSubscriptionId)
            return MessageBuilder.createMessage(ByteArray(0), headers.messageHeaders)
        }
    }

    /** listener가 실제로 소유한 PostgreSQL backend PID만 기록해 두 인스턴스 중 하나를 정확히 종료한다. */
    private class TrackingConnectionFactory(
        jdbcUrl: String,
        username: String,
        password: String,
    ) : AccountNotificationPostgresConnectionFactory {
        private val backendPid = AtomicInteger(-1)
        private val dataSource = DriverManagerDataSource(jdbcUrl, username, password)

        override val acquisitionTimeout: Duration = Duration.ofSeconds(2)

        override fun open(): Connection =
            dataSource.connection.also { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT pg_backend_pid()").use { result ->
                        check(result.next())
                        backendPid.set(result.getInt(1))
                    }
                }
            }

        fun currentBackendPid(): Int = backendPid.get()
    }

    private class LocalSimpUserRegistry(
        sessionOwners: Map<String, String>,
    ) : SimpUserRegistry {
        private val users =
            sessionOwners.entries
                .groupBy({ it.value }, { it.key })
                .mapValues { (name, sessionIds) -> LocalSimpUser(name, sessionIds.toSet()) }

        override fun getUser(userName: String): SimpUser? = users[userName]

        override fun getUsers(): Set<SimpUser> = users.values.toSet()

        override fun getUserCount(): Int = users.size

        override fun findSubscriptions(matcher: SimpSubscriptionMatcher): Set<SimpSubscription> = emptySet()
    }

    private class LocalSimpUser(
        private val userName: String,
        sessionIds: Set<String>,
    ) : SimpUser {
        private val userPrincipal = Principal { userName }
        private val userSessions: Set<SimpSession> by lazy { sessionIds.mapTo(linkedSetOf()) { LocalSimpSession(it, this) } }

        override fun getName(): String = userName

        override fun getPrincipal(): Principal = userPrincipal

        override fun hasSessions(): Boolean = userSessions.isNotEmpty()

        override fun getSession(sessionId: String): SimpSession? = userSessions.singleOrNull { it.id == sessionId }

        override fun getSessions(): Set<SimpSession> = userSessions
    }

    private class LocalSimpSession(
        private val sessionId: String,
        private val owner: SimpUser,
    ) : SimpSession {
        override fun getId(): String = sessionId

        override fun getUser(): SimpUser = owner

        override fun getSubscriptions(): Set<SimpSubscription> = emptySet()
    }

    private companion object {
        const val EXPECTED_PAYLOAD = "{\"type\":\"NOTIFICATION_CHANGED\"}"
        const val DELIVERY_TIMEOUT_MILLIS = 5_000L
        const val QUIET_TIMEOUT_MILLIS = 750L
    }
}
