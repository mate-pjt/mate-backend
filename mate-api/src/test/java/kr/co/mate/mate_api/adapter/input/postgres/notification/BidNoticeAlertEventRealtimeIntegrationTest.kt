package kr.co.mate.mate_api.adapter.input.postgres.notification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.websocket.notification.AccountNotificationStompInboundInterceptor
import kr.co.mate.mate_api.adapter.input.websocket.notification.AccountNotificationWebSocketConfiguration
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeAlertEventRecordingService
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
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
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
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
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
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
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@SpringBootTest(webEnvironment = RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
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
class BidNoticeAlertEventRealtimeIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @Autowired
    private lateinit var recordingService: BidNoticeAlertEventRecordingService

    @Autowired
    private lateinit var userRegistry: SimpUserRegistry

    @Autowired
    private lateinit var listenerHealth: AccountNotificationRealtimeHealthIndicator

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    private lateinit var client: WebSocketStompClient
    private val sessions = mutableListOf<StompSession>()
    private val json = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE accounts RESTART IDENTITY CASCADE")
        stubAuthentication(
            MAIN_TOKEN to MAIN_PRINCIPAL,
            OTHER_TOKEN to OTHER_PRINCIPAL,
        )
        client = WebSocketStompClient(StandardWebSocketClient()).also { it.start() }
    }

    @AfterEach
    fun tearDown() {
        sessions.filter(StompSession::isConnected).forEach(StompSession::disconnect)
        sessions.clear()
        client.stop()
    }

    @Test
    fun `committed bid notice event reaches actual STOMP client and REST requery returns persisted notification`() {
        val accountId = insertAccount(MAIN_PRINCIPAL, "mat174-network@example.com")
        val otherAccountId = insertAccount(OTHER_PRINCIPAL, "mat174-network-other@example.com")
        // 이 테스트는 즉시 전달을 확인한다. 두 계정 모두 야간 수신에 동의해야 실행 시각(21:00~09:00 KST)과 무관하게 알림이 보류되지 않는다.
        // 다른 계정도 동의해 두어야 밤에 잘못 전달된 알림이 보류에 가려지지 않고 아래 "받지 않음" 확인에 걸린다.
        jdbc.update("INSERT INTO account_notification_settings(account_id, night_alerts_enabled) VALUES (?, true)", accountId)
        jdbc.update("INSERT INTO account_notification_settings(account_id, night_alerts_enabled) VALUES (?, true)", otherAccountId)
        val noticeId = insertPublishedNotice()
        insertAlert(accountId, noticeId)
        val mainMessages = LinkedBlockingQueue<String>()
        val otherMessages = LinkedBlockingQueue<String>()
        connectAndSubscribe(MAIN_TOKEN, mainMessages)
        connectAndSubscribe(OTHER_TOKEN, otherMessages)
        assertThat(
            awaitCondition {
                listenerHealth.health().status == Status.UP &&
                    userRegistry
                        .getUser(accountId.toString())
                        ?.sessions
                        ?.singleOrNull()
                        ?.subscriptions
                        ?.size == 1 &&
                    userRegistry
                        .getUser(otherAccountId.toString())
                        ?.sessions
                        ?.singleOrNull()
                        ?.subscriptions
                        ?.size == 1
            },
        ).isTrue()

        TransactionTemplate(transactionManager).executeWithoutResult {
            recordingService.recordAppliedNotices(
                sourceNotices = listOf(correctionCommand()),
                appliedNoticeKeys = setOf(BidNoticeSourceKey(NOTICE_NO, NOTICE_ORDER)),
                detectedAt = DETECTED_AT,
            )
        }

        assertThat(mainMessages.poll(DELIVERY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isEqualTo(EXPECTED_SIGNAL)
        assertThat(otherMessages.poll(QUIET_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isNull()
        val page = getJson(MAIN_TOKEN, "/api/v1/me/notifications")
        assertThat(page.path("isSuccess").booleanValue()).isTrue()
        assertThat(page.path("data").path("unreadCount").longValue()).isEqualTo(1)
        val notification = page.path("data").path("content").path(0)
        assertThat(notification.path("type").stringValue()).isEqualTo("BID_NOTICE_CORRECTED")
        assertThat(notification.path("resourceId").longValue()).isEqualTo(noticeId)
        assertThat(notification.path("title").stringValue()).isEqualTo("입찰공고가 정정되었습니다")
        assertThat(notification.path("body").stringValue()).isEqualTo(NOTICE_NAME)
        assertThat(notification.path("actionPath").stringValue()).isEqualTo("/bid-notices/$noticeId")

        val unread = getJson(MAIN_TOKEN, "/api/v1/me/notifications/unread-count")
        assertThat(unread.path("isSuccess").booleanValue()).isTrue()
        assertThat(unread.path("data").path("unreadCount").longValue()).isEqualTo(1)
        val otherPage = getJson(OTHER_TOKEN, "/api/v1/me/notifications")
        assertThat(otherPage.path("isSuccess").booleanValue()).isTrue()
        assertThat(otherPage.path("data").path("unreadCount").longValue()).isZero()
        assertThat(otherPage.path("data").path("content").size()).isZero()
        val otherUnread = getJson(OTHER_TOKEN, "/api/v1/me/notifications/unread-count")
        assertThat(otherUnread.path("isSuccess").booleanValue()).isTrue()
        assertThat(otherUnread.path("data").path("unreadCount").longValue()).isZero()
        assertThat(mainMessages.poll(QUIET_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isNull()
    }

    private fun connectAndSubscribe(
        token: String,
        messages: LinkedBlockingQueue<String>,
    ): StompSession {
        val connected =
            client
                .connectAsync(
                    "ws://localhost:$port${AccountNotificationWebSocketConfiguration.ENDPOINT}",
                    WebSocketHttpHeaders().apply { origin = FRONTEND_ORIGIN },
                    StompHeaders().apply { add(HttpHeaders.AUTHORIZATION, "Bearer $token") },
                    object : StompSessionHandlerAdapter() {},
                ).get(CONNECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
        connected.subscribe(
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
        sessions += connected
        return connected
    }

    private fun getJson(
        token: String,
        path: String,
    ) = HttpClient
        .newHttpClient()
        .send(
            HttpRequest
                .newBuilder(URI("http://localhost:$port$path"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        ).also { response -> assertThat(response.statusCode()).isEqualTo(200) }
        .body()
        .let { json.readTree(it) }

    private fun insertAccount(
        principal: AccountPrincipal,
        email: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(id,email,status) VALUES (?,?,'ACTIVE') RETURNING id",
                Long::class.java,
                principal.accountId,
                email,
            ),
        )

    private fun insertPublishedNotice(): Long {
        val noticeId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO bid_notices(
                        bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,notice_published_at
                    ) VALUES (?,?,?,'CONSTRUCTION','MODIFIED',?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    NOTICE_NO,
                    NOTICE_ORDER,
                    NOTICE_NAME,
                    DETECTED_AT.minusDays(1),
                ),
            )
        jdbc.update(
            "INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?)",
            noticeId,
            DETECTED_AT.minusHours(1),
        )
        return noticeId
    }

    private fun insertAlert(
        accountId: Long,
        noticeId: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO account_bid_notice_alerts(
                account_id,bid_notice_id,registered_at,created_at,updated_at
            ) VALUES (?,?,?,?,?)
            """.trimIndent(),
            accountId,
            noticeId,
            DETECTED_AT.minusMinutes(1),
            DETECTED_AT.minusMinutes(1),
            DETECTED_AT.minusMinutes(1),
        )
    }

    private fun correctionCommand() =
        BidNoticeUpsertCommand(
            bidNtceNo = NOTICE_NO,
            bidNtceOrd = NOTICE_ORDER,
            sourceVersionAt = DETECTED_AT,
            noticeName = NOTICE_NAME,
            noticePublishedAt = DETECTED_AT.minusDays(1),
            status = BidNoticeStatus.MODIFIED,
            noticeChangedAt = DETECTED_AT.minusMinutes(5),
        )

    private fun awaitCondition(condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + CONNECT_TIMEOUT.toNanos()
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(25)
        }
        return condition()
    }

    private fun stubAuthentication(vararg principals: Pair<String, AccountPrincipal>) {
        val byToken = principals.toMap()
        doAnswer { invocation ->
            val command = invocation.getArgument<AccessAuthenticationCommand>(0)
            byToken[command.accessToken] ?: throw MateException(AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
        }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private companion object {
        const val FRONTEND_ORIGIN = "https://app.mate.example"
        const val MAIN_TOKEN = "mat174.main.header.payload.signature"
        const val OTHER_TOKEN = "mat174.other.header.payload.signature"
        const val NOTICE_NO = "MAT174-NETWORK"
        const val NOTICE_ORDER = "000"
        const val NOTICE_NAME = "MAT-174 실제 연결 공고"
        const val EXPECTED_SIGNAL = "{\"type\":\"NOTIFICATION_CHANGED\"}"
        val MAIN_PRINCIPAL = AccountPrincipal(174L, UUID.fromString("00000000-0000-0000-0000-000000000174"))
        val OTHER_PRINCIPAL = AccountPrincipal(175L, UUID.fromString("00000000-0000-0000-0000-000000000175"))
        val DETECTED_AT: OffsetDateTime = OffsetDateTime.parse("2020-01-02T09:00:00+09:00")
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(5)
        val DELIVERY_TIMEOUT: Duration = Duration.ofSeconds(5)
        val QUIET_TIMEOUT: Duration = Duration.ofMillis(750)
    }
}
