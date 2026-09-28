package kr.co.mate.mate_api.adapter.input.websocket.notification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.health.contributor.Status
import org.springframework.boot.logging.LogLevel
import org.springframework.boot.logging.LoggingSystem
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.messaging.simp.stomp.ConnectionLostException
import org.springframework.messaging.simp.stomp.StompFrameHandler
import org.springframework.messaging.simp.stomp.StompHeaders
import org.springframework.messaging.simp.stomp.StompSession
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter
import org.springframework.messaging.simp.user.SimpUserRegistry
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.web.socket.WebSocketHttpHeaders
import org.springframework.web.socket.client.standard.StandardWebSocketClient
import org.springframework.web.socket.messaging.WebSocketStompClient
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.lang.reflect.Type
import java.net.Socket
import java.security.SecureRandom
import java.time.Duration
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@SpringBootTest(webEnvironment = RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@ExtendWith(OutputCaptureExtension::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=operations-token",
        "mate.internal-api.token-required=true",
        "mate.auth.http.frontend-origin=https://app.mate.example",
        "mate.auth.http.allowed-frontend-origins[0]=https://app.mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
        "mate.auth.http.refresh-origin-required=true",
    ],
)
class AccountNotificationStompWebSocketIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var userRegistry: SimpUserRegistry

    @Autowired
    private lateinit var listenerHealth: kr.co.mate.mate_api.adapter.input.postgres.notification.AccountNotificationRealtimeHealthIndicator

    @Autowired
    private lateinit var loggingSystem: LoggingSystem

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    private val clients = CopyOnWriteArrayList<WebSocketStompClient>()
    private val sessions = CopyOnWriteArrayList<StompSession>()

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE account_notifications, accounts RESTART IDENTITY CASCADE")
    }

    @AfterEach
    fun tearDown() {
        sessions.filter(StompSession::isConnected).forEach { session -> runCatching(session::disconnect) }
        clients.forEach(WebSocketStompClient::stop)
    }

    @Test
    fun `real CONNECT principal reaches two same-account subscriptions and a committed row reaches only those sessions`() {
        val accountId = insertAccount("stomp-main@example.com")
        val otherAccountId = insertAccount("stomp-other@example.com")
        stubAuthentication(
            MAIN_TOKEN to AccountPrincipal(accountId, UUID.fromString("00000000-0000-0000-0000-000000000171")),
            OTHER_TOKEN to AccountPrincipal(otherAccountId, UUID.fromString("00000000-0000-0000-0000-000000000172")),
        )
        val firstMessages = LinkedBlockingQueue<String>()
        val secondMessages = LinkedBlockingQueue<String>()
        val otherMessages = LinkedBlockingQueue<String>()
        val first = connect(MAIN_TOKEN)
        val second = connect(MAIN_TOKEN)
        val other = connect(OTHER_TOKEN)

        subscribe(first, firstMessages)
        subscribe(second, secondMessages)
        subscribe(other, otherMessages)
        assertThat(
            awaitCondition {
                userRegistry.getUser(accountId.toString())?.sessions?.size == 2 &&
                    userRegistry.getUser(otherAccountId.toString())?.sessions?.size == 1 &&
                    userRegistry.getUser(accountId.toString())?.sessions?.all { it.subscriptions.size == 1 } == true &&
                    userRegistry.getUser(otherAccountId.toString())?.sessions?.all { it.subscriptions.size == 1 } == true
            },
        ).isTrue()
        assertThat(awaitCondition { listenerHealth.health().status == Status.UP }).isTrue()

        insertNotification(accountId)

        assertThat(firstMessages.poll(DELIVERY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isEqualTo(EXPECTED_PAYLOAD)
        assertThat(secondMessages.poll(DELIVERY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isEqualTo(EXPECTED_PAYLOAD)
        assertThat(otherMessages.poll(QUIET_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isNull()
        assertThat(firstMessages.poll(QUIET_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isNull()
        assertThat(secondMessages.poll(QUIET_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isNull()
        assertThat(userRegistry.getUser(accountId.toString())?.principal?.name).isEqualTo(accountId.toString())
    }

    @Test
    fun `missing foreign and backend same-origin handshakes return 403 without upgrading`() {
        listOf(null, "https://foreign.mate.example", "http://localhost:$port").forEach { origin ->
            assertThat(rawHandshakeStatus(origin)).describedAs("origin=%s", origin).isEqualTo(403)
        }
    }

    @Test
    fun `query token alone upgrades only to an unauthenticated CONNECT rejection`() {
        val handler = RecordingSessionHandler()
        val client = stompClient()

        assertThatThrownBy {
            client
                .connectAsync(
                    "$webSocketUrl?access_token=$MAIN_TOKEN",
                    handshakeHeaders(FRONTEND_ORIGIN),
                    StompHeaders(),
                    handler,
                ).get(CONNECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
        }.hasRootCauseInstanceOf(ConnectionLostException::class.java)
        verifyNoInteractions(authentication)
        assertThat(handler.failures.poll(CONNECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isNotNull()
    }

    @Test
    fun `forbidden broker destination closes the actual authenticated STOMP session`() {
        val accountId = insertAccount("stomp-forbidden@example.com")
        stubAuthentication(MAIN_TOKEN to AccountPrincipal(accountId, UUID.randomUUID()))
        val handler = RecordingSessionHandler()
        val session = connect(MAIN_TOKEN, handler)

        session.subscribe("/queue/notification-changes", PayloadFrameHandler(LinkedBlockingQueue()))

        assertThat(handler.failures.poll(CONNECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isNotNull()
        assertThat(awaitCondition { !session.isConnected }).isTrue()
    }

    @Test
    fun `actual server logging suppresses valid and rejected CONNECT tokens`(output: CapturedOutput) {
        val accountId = insertAccount("stomp-log-privacy@example.com")
        stubAuthentication(LOG_VALID_TOKEN to AccountPrincipal(accountId, UUID.randomUUID()))

        connect(LOG_VALID_TOKEN)
        val handler = RecordingSessionHandler()
        val rejectedClient = stompClient()
        assertThatThrownBy {
            rejectedClient
                .connectAsync(
                    webSocketUrl,
                    handshakeHeaders(FRONTEND_ORIGIN),
                    StompHeaders().apply { add(HttpHeaders.AUTHORIZATION, "Bearer $LOG_REJECTED_TOKEN") },
                    handler,
                ).get(CONNECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
        }.hasRootCauseInstanceOf(ConnectionLostException::class.java)
        assertThat(handler.failures.poll(CONNECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isNotNull()

        val nonCanonicalHandler = RecordingSessionHandler()
        val nonCanonicalClient = stompClient()
        assertThatThrownBy {
            nonCanonicalClient
                .connectAsync(
                    webSocketUrl,
                    handshakeHeaders(FRONTEND_ORIGIN),
                    StompHeaders().apply {
                        add(LOWERCASE_AUTHORIZATION, "Bearer $LOG_LOWERCASE_TOKEN")
                        add(MIXED_CASE_AUTHORIZATION, "Bearer $LOG_MIXED_CASE_TOKEN")
                    },
                    nonCanonicalHandler,
                ).get(CONNECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
        }.hasRootCauseInstanceOf(ConnectionLostException::class.java)
        assertThat(nonCanonicalHandler.failures.poll(CONNECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isNotNull()

        sendMalformedStompConnect(LOG_DECODE_FAILURE_TOKEN)

        assertThat(requireNotNull(loggingSystem.getLoggerConfiguration(STOMP_DECODER_LOGGER)).effectiveLevel)
            .isEqualTo(LogLevel.OFF)
        assertThat(requireNotNull(loggingSystem.getLoggerConfiguration(SIMP_LOGGING_LOGGER)).effectiveLevel)
            .isEqualTo(LogLevel.OFF)
        assertThat(requireNotNull(loggingSystem.getLoggerConfiguration(STOMP_SUB_PROTOCOL_LOGGER)).effectiveLevel)
            .isEqualTo(LogLevel.OFF)
        assertThat(output.all)
            .doesNotContain(
                LOG_VALID_TOKEN,
                LOG_REJECTED_TOKEN,
                LOG_LOWERCASE_TOKEN,
                LOG_MIXED_CASE_TOKEN,
                LOG_DECODE_FAILURE_TOKEN,
            )
    }

    private fun stubAuthentication(vararg principals: Pair<String, AccountPrincipal>) {
        val byToken = principals.toMap()
        doAnswer { invocation ->
            val command = invocation.getArgument<AccessAuthenticationCommand>(0)
            byToken[command.accessToken] ?: throw MateException(AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
        }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun connect(
        token: String,
        handler: RecordingSessionHandler = RecordingSessionHandler(),
    ): StompSession {
        val session =
            stompClient()
                .connectAsync(
                    webSocketUrl,
                    handshakeHeaders(FRONTEND_ORIGIN),
                    StompHeaders().apply { add(HttpHeaders.AUTHORIZATION, "Bearer $token") },
                    handler,
                ).get(CONNECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
        sessions += session
        return session
    }

    private fun stompClient(): WebSocketStompClient =
        WebSocketStompClient(StandardWebSocketClient()).also {
            clients += it
            it.start()
        }

    private fun subscribe(
        session: StompSession,
        messages: LinkedBlockingQueue<String>,
    ) {
        session.subscribe(AccountNotificationStompInboundInterceptor.SUBSCRIPTION_DESTINATION, PayloadFrameHandler(messages))
    }

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertNotification(accountId: Long) {
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) " +
                "VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',1,?,CURRENT_TIMESTAMP)",
            accountId,
            "stomp:${UUID.randomUUID()}",
        )
    }

    private fun rawHandshakeStatus(origin: String?): Int {
        Socket("localhost", port).use { socket ->
            socket.soTimeout = CONNECT_TIMEOUT.toMillis().toInt()
            val key = Base64.getEncoder().encodeToString(ByteArray(16).also(secureRandom::nextBytes))
            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.US_ASCII)
            writer.write("GET ${AccountNotificationWebSocketConfiguration.ENDPOINT} HTTP/1.1\r\n")
            writer.write("Host: localhost:$port\r\n")
            writer.write("Upgrade: websocket\r\n")
            writer.write("Connection: Upgrade\r\n")
            writer.write("Sec-WebSocket-Key: $key\r\n")
            writer.write("Sec-WebSocket-Version: 13\r\n")
            origin?.let { writer.write("Origin: $it\r\n") }
            writer.write("\r\n")
            writer.flush()
            val statusLine = requireNotNull(BufferedReader(InputStreamReader(socket.getInputStream())).readLine())
            return statusLine.split(' ')[1].toInt()
        }
    }

    private fun sendMalformedStompConnect(canary: String) {
        Socket("localhost", port).use { socket ->
            socket.soTimeout = CONNECT_TIMEOUT.toMillis().toInt()
            val key = Base64.getEncoder().encodeToString(ByteArray(16).also(secureRandom::nextBytes))
            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.US_ASCII)
            writer.write("GET ${AccountNotificationWebSocketConfiguration.ENDPOINT} HTTP/1.1\r\n")
            writer.write("Host: localhost:$port\r\n")
            writer.write("Upgrade: websocket\r\n")
            writer.write("Connection: Upgrade\r\n")
            writer.write("Sec-WebSocket-Key: $key\r\n")
            writer.write("Sec-WebSocket-Version: 13\r\n")
            writer.write("Origin: $FRONTEND_ORIGIN\r\n")
            writer.write("\r\n")
            writer.flush()

            val input = socket.getInputStream()
            assertThat(readHttpHeaders(input)).startsWith("HTTP/1.1 101")
            writeMaskedTextFrame(socket.getOutputStream(), "CONNECT\naccept-version:1.2\n$canary\n\n\u0000")

            val responseFirstByte = input.read()
            assertThat(responseFirstByte).isGreaterThanOrEqualTo(0)
            assertThat(responseFirstByte and WEB_SOCKET_OPCODE_MASK).isEqualTo(WEB_SOCKET_TEXT_OPCODE)
        }
    }

    private fun readHttpHeaders(input: InputStream): String {
        val bytes = ByteArrayOutputStream()
        var trailingBytes = 0
        repeat(MAX_HTTP_HEADER_BYTES) {
            val value = input.read()
            require(value >= 0) { "WebSocket handshake ended before the response headers were complete" }
            bytes.write(value)
            trailingBytes = (trailingBytes shl 8) or value
            if (trailingBytes == HTTP_HEADER_END) return bytes.toString(Charsets.US_ASCII)
        }
        error("WebSocket handshake response headers exceeded $MAX_HTTP_HEADER_BYTES bytes")
    }

    private fun writeMaskedTextFrame(
        output: OutputStream,
        text: String,
    ) {
        val payload = text.toByteArray(Charsets.UTF_8)
        require(payload.size < WEB_SOCKET_EXTENDED_LENGTH) { "Test STOMP frame must use the short WebSocket length form" }
        val mask = ByteArray(4).also(secureRandom::nextBytes)
        val maskedPayload = ByteArray(payload.size) { index -> (payload[index].toInt() xor mask[index % mask.size].toInt()).toByte() }
        output.write(WEB_SOCKET_FIN_TEXT)
        output.write(WEB_SOCKET_MASK_FLAG or payload.size)
        output.write(mask)
        output.write(maskedPayload)
        output.flush()
    }

    private fun handshakeHeaders(origin: String) = WebSocketHttpHeaders().apply { this.origin = origin }

    private fun awaitCondition(
        timeout: Duration = CONNECT_TIMEOUT,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(25)
        }
        return condition()
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private class PayloadFrameHandler(
        private val messages: LinkedBlockingQueue<String>,
    ) : StompFrameHandler {
        override fun getPayloadType(headers: StompHeaders): Type = ByteArray::class.java

        override fun handleFrame(
            headers: StompHeaders,
            payload: Any?,
        ) {
            messages.add((payload as ByteArray).toString(Charsets.UTF_8))
        }
    }

    private class RecordingSessionHandler : StompSessionHandlerAdapter() {
        val failures = LinkedBlockingQueue<Throwable>()

        override fun handleException(
            session: StompSession,
            command: org.springframework.messaging.simp.stomp.StompCommand?,
            headers: StompHeaders,
            payload: ByteArray,
            exception: Throwable,
        ) {
            failures.add(exception)
        }

        override fun handleTransportError(
            session: StompSession,
            exception: Throwable,
        ) {
            failures.add(exception)
        }
    }

    private val webSocketUrl: String
        get() = "ws://localhost:$port${AccountNotificationWebSocketConfiguration.ENDPOINT}"

    private companion object {
        const val FRONTEND_ORIGIN = "https://app.mate.example"
        const val MAIN_TOKEN = "main.header.payload.signature"
        const val OTHER_TOKEN = "other.header.payload.signature"
        const val LOG_VALID_TOKEN = "valid-log-privacy.header.payload.signature"
        const val LOG_REJECTED_TOKEN = "rejected-log-privacy.header.payload.signature"
        const val LOG_LOWERCASE_TOKEN = "lowercase-log-privacy.header.payload.signature"
        const val LOG_MIXED_CASE_TOKEN = "mixed-case-log-privacy.header.payload.signature"
        const val LOG_DECODE_FAILURE_TOKEN = "decode-failure-log-privacy.header.payload.signature"
        const val LOWERCASE_AUTHORIZATION = "authorization"
        const val MIXED_CASE_AUTHORIZATION = "aUtHoRiZaTiOn"
        const val STOMP_DECODER_LOGGER = "org.springframework.messaging.simp.stomp.StompDecoder"
        const val SIMP_LOGGING_LOGGER = "org.springframework.web.SimpLogging"
        const val STOMP_SUB_PROTOCOL_LOGGER = "org.springframework.web.socket.messaging.StompSubProtocolHandler"
        const val EXPECTED_PAYLOAD = "{\"type\":\"NOTIFICATION_CHANGED\"}"
        const val MAX_HTTP_HEADER_BYTES = 8 * 1024
        const val HTTP_HEADER_END = 0x0D0A0D0A
        const val WEB_SOCKET_FIN_TEXT = 0x81
        const val WEB_SOCKET_MASK_FLAG = 0x80
        const val WEB_SOCKET_EXTENDED_LENGTH = 126
        const val WEB_SOCKET_OPCODE_MASK = 0x0F
        const val WEB_SOCKET_TEXT_OPCODE = 0x01
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(5)
        val DELIVERY_TIMEOUT: Duration = Duration.ofSeconds(5)
        val QUIET_TIMEOUT: Duration = Duration.ofMillis(750)
        val secureRandom = SecureRandom()
    }
}
