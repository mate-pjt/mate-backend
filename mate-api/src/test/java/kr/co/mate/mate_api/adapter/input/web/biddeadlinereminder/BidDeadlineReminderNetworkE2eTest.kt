package kr.co.mate.mate_api.adapter.input.web.biddeadlinereminder

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.postgres.notification.AccountNotificationRealtimeHealthIndicator
import kr.co.mate.mate_api.adapter.input.websocket.notification.AccountNotificationStompInboundInterceptor
import kr.co.mate.mate_api.adapter.input.websocket.notification.AccountNotificationWebSocketConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder.ReminderClockConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder.ReminderMutableClock
import kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder.ReminderTestData
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.ProcessBidDeadlineRemindersUseCase
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.health.contributor.Status
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.messaging.simp.stomp.StompFrameHandler
import org.springframework.messaging.simp.stomp.StompHeaders
import org.springframework.messaging.simp.stomp.StompSession
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter
import org.springframework.messaging.simp.user.SimpUserRegistry
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.web.socket.WebSocketHttpHeaders
import org.springframework.web.socket.client.standard.StandardWebSocketClient
import org.springframework.web.socket.messaging.WebSocketStompClient
import tools.jackson.databind.json.JsonMapper
import java.lang.reflect.Type
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "mate.bid-deadline-reminder.scheduler-enabled=false",
        "mate.internal-api.ingestion-token=independent-network-operations",
        "mate.internal-api.token-required=true",
        "mate.auth.http.frontend-origin=https://app.mate.example",
        "mate.auth.http.allowed-frontend-origins[0]=https://app.mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
        "mate.auth.http.refresh-origin-required=true",
    ],
)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, ReminderClockConfiguration::class)
class BidDeadlineReminderNetworkE2eTest {
    @LocalServerPort private var port: Int = 0

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var clock: ReminderMutableClock

    @Autowired private lateinit var worker: ProcessBidDeadlineRemindersUseCase

    @Autowired private lateinit var userRegistry: SimpUserRegistry

    @Autowired private lateinit var listenerHealth: AccountNotificationRealtimeHealthIndicator

    @MockitoBean private lateinit var authentication: AccessAuthenticationUseCase
    private lateinit var data: ReminderTestData
    private lateinit var client: WebSocketStompClient
    private lateinit var http: HttpClient
    private val sessions = mutableListOf<StompSession>()
    private val json = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        data = ReminderTestData(jdbc)
        data.reset()
        clock.current.set(data.now.toInstant())
        data.accounts(2)
        val principals =
            mapOf(
                "network-main" to AccountPrincipal(1, UUID.fromString("00000000-0000-0000-0000-000000000001")),
                "network-other" to AccountPrincipal(2, UUID.fromString("00000000-0000-0000-0000-000000000002")),
            )
        // 신원 해석 경계만 stub한다. HTTP/WS 보안 필터부터 저장·LISTEN/NOTIFY·broker는 실제 객체다.
        doAnswer { invocation ->
            principals[invocation.getArgument<AccessAuthenticationCommand>(0).accessToken]
                ?: throw MateException(AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
        }.`when`(authentication).authenticate(anyAccessCommand())
        client = WebSocketStompClient(StandardWebSocketClient()).also { it.start() }
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    }

    @AfterEach
    fun tearDown() {
        sessions.filter(StompSession::isConnected).forEach(StompSession::disconnect)
        sessions.clear()
        client.stop()
        http.close()
    }

    @Test
    fun reminder_commitSignalsRealSocket_httpReadAndIsolationMatchDatabase_rollbackStaysSilent() {
        data.rule(30)
        val notice = data.notice()
        data.follow(1, notice)
        val main = LinkedBlockingQueue<String>()
        val other = LinkedBlockingQueue<String>()
        connect("network-main", main)
        connect("network-other", other)
        awaitReady()
        assertThat(request("network-main", "/api/v1/me/notifications/unread-count").path("data").path("unreadCount").longValue()).isZero()
        assertThat(request("network-other", "/api/v1/me/notifications/unread-count").path("data").path("unreadCount").longValue()).isZero()

        val result = worker.processDue()
        assertThat(result.createdNotifications).isOne()
        assertThat(result.failedBatches).isZero()
        assertThat(main.poll(5, TimeUnit.SECONDS)).isEqualTo(SIGNAL)
        assertThat(other.poll(750, TimeUnit.MILLISECONDS)).isNull()
        val page = request("network-main", "/api/v1/me/notifications").path("data")
        assertThat(page.path("content").size()).isOne()
        assertThat(page.path("unreadCount").longValue()).isOne()
        val notification = page.path("content").path(0)
        val notificationId = notification.path("notificationId").longValue()
        assertThat(notification.path("type").stringValue()).isEqualTo("BID_NOTICE_DEADLINE_REMINDER")
        assertThat(notification.path("resourceId").longValue()).isEqualTo(notice)
        assertThat(notification.path("title").stringValue()).isEqualTo("입찰 마감 사전 안내: 독립 검증 공고")
        assertThat(notification.path("body").stringValue()).isEqualTo("독립 검증 공고\n입찰 마감: 2026-09-05T21:10:00+09:00\n알림 기준: 30분 전")
        assertThat(notification.path("actionPath").stringValue()).isEqualTo("/bid-notices/$notice")
        assertThat(
            jdbc.queryForObject(
                "SELECT notification_id FROM bid_deadline_reminder_deliveries WHERE account_id=1 AND bid_notice_id=?",
                Long::class.java,
                notice,
            ),
        ).isEqualTo(notificationId)
        val otherPage = request("network-other", "/api/v1/me/notifications").path("data")
        assertThat(otherPage.path("content").size()).isZero()
        assertThat(otherPage.path("unreadCount").longValue()).isZero()
        val denied = request("network-other", "/api/v1/me/notifications/$notificationId/read", "PATCH", 404)
        assertThat(denied.path("isSuccess").booleanValue()).isFalse()
        assertThat(denied.path("code").stringValue()).isEqualTo("AN001")
        assertThat(request("network-main", "/api/v1/me/notifications/unread-count").path("data").path("unreadCount").longValue()).isOne()
        val read = request("network-main", "/api/v1/me/notifications/$notificationId/read", "PATCH").path("data")
        assertThat(read.path("readAt").stringValue()).isNotBlank()
        assertThat(main.poll(5, TimeUnit.SECONDS)).isEqualTo(SIGNAL)
        assertThat(request("network-main", "/api/v1/me/notifications/unread-count").path("data").path("unreadCount").longValue()).isZero()
        assertThat(request("network-main", "/api/v1/me/notifications?unreadOnly=true").path("data").path("content").size()).isZero()
        assertThat(
            request("network-main", "/api/v1/me/notifications")
                .path("data")
                .path("content")
                .path(0)
                .path("readAt"),
        ).isEqualTo(read.path("readAt"))
        assertThat(worker.processDue().createdNotifications).isZero()
        assertThat(main.poll(750, TimeUnit.MILLISECONDS)).isNull()
        assertThat(other.poll(750, TimeUnit.MILLISECONDS)).isNull()

        val originalNotifications = jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")
        val originalDeliveries = jdbc.queryForList("SELECT * FROM bid_deadline_reminder_deliveries")
        val bad = data.notice(2)
        data.follow(1, bad)
        jdbc.execute(
            "ALTER TABLE bid_deadline_reminder_deliveries ADD CONSTRAINT independent_network_rollback CHECK(bid_notice_id <> $bad)",
        )
        try {
            val failed = worker.processDue()
            assertThat(failed.failedBatches).isOne()
            assertThat(failed.createdNotifications).isZero()
            assertThat(jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")).isEqualTo(originalNotifications)
            assertThat(jdbc.queryForList("SELECT * FROM bid_deadline_reminder_deliveries")).isEqualTo(originalDeliveries)
            assertThat(main.poll(750, TimeUnit.MILLISECONDS)).isNull()
            assertThat(other.poll(750, TimeUnit.MILLISECONDS)).isNull()
        } finally {
            jdbc.execute("ALTER TABLE bid_deadline_reminder_deliveries DROP CONSTRAINT independent_network_rollback")
        }
        assertThat(request("network-main", "/api/v1/me/notifications").path("data").path("content").size()).isOne()
        println(
            "MAT176 backend network E2E: real HTTP/WS localhost:$port, PostgreSQL notification+ledger commit, two authenticated socket subscriptions, read/unread/isolation and rollback silence verified",
        )
    }

    private fun request(
        token: String,
        path: String,
        method: String = "GET",
        status: Int = 200,
    ) = http
        .send(
            HttpRequest
                .newBuilder(URI("http://localhost:$port$path"))
                .timeout(Duration.ofSeconds(5))
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        ).also {
            assertThat(it.statusCode()).isEqualTo(status)
            if (status == 200) assertThat(it.headers().firstValue("Cache-Control").orElse("")).contains("no-store")
        }.body()
        .let { json.readTree(it) }
        .also {
            if (status == 200) assertThat(it.path("isSuccess").booleanValue()).isTrue()
        }

    private fun connect(
        token: String,
        messages: LinkedBlockingQueue<String>,
    ) {
        val session =
            client
                .connectAsync(
                    "ws://localhost:$port${AccountNotificationWebSocketConfiguration.ENDPOINT}",
                    WebSocketHttpHeaders().apply { origin = "https://app.mate.example" },
                    StompHeaders().apply { add(HttpHeaders.AUTHORIZATION, "Bearer $token") },
                    object : StompSessionHandlerAdapter() {},
                ).get(5, TimeUnit.SECONDS)
        sessions += session
        session.subscribe(
            AccountNotificationStompInboundInterceptor.SUBSCRIPTION_DESTINATION,
            object : StompFrameHandler {
                override fun getPayloadType(headers: StompHeaders): Type = ByteArray::class.java

                override fun handleFrame(
                    headers: StompHeaders,
                    payload: Any?,
                ) {
                    messages.add((payload as ByteArray).toString(Charsets.UTF_8))
                }
            },
        )
    }

    private fun awaitReady() {
        fun ready() =
            listenerHealth.health().status == Status.UP &&
                (1..2).all {
                    userRegistry
                        .getUser(it.toString())
                        ?.sessions
                        ?.singleOrNull()
                        ?.subscriptions
                        ?.size == 1
                }
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!ready() && System.nanoTime() < until) LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10))
        assertThat(ready()).isTrue()
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private companion object {
        const val SIGNAL = "{\"type\":\"NOTIFICATION_CHANGED\"}"
    }
}
