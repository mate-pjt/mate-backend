package kr.co.mate.mate_api.adapter.input.web.notification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationDeleteAllCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationMarkReadCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadQuery
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 인증 주체만 합성 대역을 쓰고 HTTP·서비스·transaction·jOOQ·PostgreSQL은 실제 경로로 검증한다. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "mate.auth.http.frontend-origin=https://local.mate-bid.com:3000",
        "mate.auth.http.allowed-frontend-origins[0]=https://local.mate-bid.com:3000",
    ],
)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AccountNotificationDeletionIntegrationTest {
    @LocalServerPort private var port: Int = 0

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var mapper: JsonMapper

    @Autowired private lateinit var notifications: AccountNotificationPort

    @Autowired private lateinit var transactions: PlatformTransactionManager

    @MockitoBean private lateinit var authentication: AccessAuthenticationUseCase
    private val http = HttpClient.newHttpClient()

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE account_notifications, accounts RESTART IDENTITY CASCADE")
        jdbc.update(
            "INSERT INTO accounts(id,email,status) VALUES " +
                "(42,'notification-e2e@example.invalid','ACTIVE'),(43,'other-e2e@example.invalid','ACTIVE')",
        )
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,title_sn" +
                "apshot,body_snapshot,created_at,read_at) " +
                "SELECT 42,'ADMIN_DIRECT_NOTIFICATION',n,'browser-e2e:'||n,'알림 삭제 검증 '||lpad(n::text," +
                "3,'0'),'합성 알림 #'||n,?::timestamptz - n * interval '1 second',CASE WHEN n%3=0 THEN ?:" +
                ":timestamptz ELSE NULL END FROM generate_series(1,45) n",
            NOW,
            NOW,
        )
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_" +
                "at) SELECT 43,'ADMIN_DIRECT_NOTIFICATION',n,'other:'||n,? FROM generate_series(1,3) n",
            NOW,
        )
        doAnswer { AccountPrincipal(42, SESSION_ID) }.`when`(authentication).authenticate(
            any(AccessAuthenticationCommand::class.java) ?: AccessAuthenticationCommand("mat254-browser-e2e"),
        )
    }

    @Test
    fun actualHttpDeletionPreservesOwnerAndPaginationAndTombstones() {
        assertThat(
            mapper
                .readTree(request("GET", "/api/v1/me/notifications?size=20&page=0").body())
                .path("data")
                .path("totalElements")
                .longValue(),
        ).isEqualTo(45)
        val selected = request("POST", "/api/v1/me/notification-deletions", """{"scope":"SELECTED","notificationIds":[1,1,2,46,999999]}""")
        assertThat(selected.statusCode()).isEqualTo(200)
        assertThat(selected.headers().firstValue("cache-control").orElse("")).isEqualTo("no-store")
        assertThat(
            mapper
                .readTree(selected.body())
                .path("data")
                .path("deletedCount")
                .longValue(),
        ).isEqualTo(2)
        assertThat(
            mapper
                .readTree(selected.body())
                .path("data")
                .path("unreadCount")
                .longValue(),
        ).isEqualTo(28)
        val page = mapper.readTree(request("GET", "/api/v1/me/notifications?size=20&page=0").body()).path("data")
        assertThat(page.path("totalElements").longValue()).isEqualTo(43)
        assertThat(page.path("content").size()).isEqualTo(20)
        assertThat(
            page
                .path("content")
                .get(0)
                .path("notificationId")
                .longValue(),
        ).isEqualTo(3)
        assertThat(request("PATCH", "/api/v1/me/notifications/1/read").statusCode()).isEqualTo(404)
        val all = mapper.readTree(request("POST", "/api/v1/me/notification-deletions", """{"scope":"ALL"}""").body()).path("data")
        assertThat(all.path("deletedCount").longValue()).isEqualTo(43)
        assertThat(all.path("unreadCount").longValue()).isZero()
        assertThat(
            mapper
                .readTree(
                    request("POST", "/api/v1/me/notification-deletions", """{"scope":"ALL"}""").body(),
                ).path("data")
                .path("deletedCount")
                .longValue(),
        ).isZero()
        assertFinalDatabase()
    }

    @Test
    fun aReadWaitingBehindDeletionRechecksTheDeletedPredicate() {
        val executor = Executors.newSingleThreadExecutor()
        val entered = CountDownLatch(1)
        val readerPid = AtomicInteger()
        try {
            jdbc.dataSource!!.connection.use { deleting ->
                deleting.autoCommit = false
                deleting.prepareStatement("UPDATE account_notifications SET deleted_at=? WHERE id=1").use {
                    it.setObject(1, NOW)
                    it.executeUpdate()
                }
                val result =
                    executor.submit<Boolean> {
                        TransactionTemplate(transactions).execute {
                            readerPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                            entered.countDown()
                            notifications.markRead(AccountNotificationMarkReadCommand(1, 42, NOW.plusMinutes(1)))
                        }!!
                    }
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                var blocked = false
                while (!blocked && System.nanoTime() < deadline) {
                    blocked = jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?))>0", Boolean::class.java, readerPid.get())!!
                    if (!blocked) Thread.sleep(10)
                }
                assertThat(blocked).isTrue()
                deleting.commit()
                assertThat(result.get(5, TimeUnit.SECONDS)).isFalse()
            }
            assertThat(notifications.findById(1, VISIBLE_AT)).isNull()
            assertThat(
                jdbc.queryForObject(
                    "SELECT count(*) FROM account_notifications WHERE id=1 AND read_at IS NULL AND deleted_at IS NOT NULL",
                    Long::class.java,
                ),
            ).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun httpAccepts1000IdsAndRejects1001BeforeDeduplication() {
        val accepted =
            request(
                "POST",
                "/api/v1/me/notification-deletions",
                "{\"scope\":\"SELECTED\",\"notificationIds\":[" + List(1000) { "1" }.joinToString(",") + "]}",
            )
        assertThat(accepted.statusCode()).isEqualTo(200)
        assertThat(
            mapper
                .readTree(accepted.body())
                .path("data")
                .path("deletedCount")
                .longValue(),
        ).isEqualTo(1)
        val rejected =
            request(
                "POST",
                "/api/v1/me/notification-deletions",
                "{\"scope\":\"SELECTED\",\"notificationIds\":[" + List(1001) { "2" }.joinToString(",") + "]}",
            )
        assertThat(rejected.statusCode()).isEqualTo(400)
        assertThat(notifications.findById(2, VISIBLE_AT)).isNotNull()
    }

    @Test
    fun allDeletionKeepsAnArrivalCommittedWhileItsSqlIsWaitingAndNextAllDeletesIt() {
        val executor = Executors.newSingleThreadExecutor()
        val entered = CountDownLatch(1)
        val updaterPid = AtomicInteger()
        try {
            jdbc.dataSource!!.connection.use { holder ->
                holder.autoCommit = false
                holder.createStatement().use { it.execute("SELECT id FROM account_notifications WHERE id=1 FOR UPDATE") }
                val result =
                    executor.submit<Long> {
                        TransactionTemplate(transactions).execute {
                            updaterPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                            entered.countDown()
                            notifications.deleteAll(AccountNotificationDeleteAllCommand(42, NOW))
                        }!!
                    }
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                var blocked = false
                while (!blocked && System.nanoTime() < deadline) {
                    blocked = jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?))>0", Boolean::class.java, updaterPid.get())!!
                    if (!blocked) Thread.sleep(10)
                }
                assertThat(blocked).isTrue()
                // UPDATE가 이미 시작돼 row lock을 기다리는 동안 새 사건을 별도 거래로 commit한다.
                notifications.insert(
                    AccountNotificationInsertCommand(
                        setOf(42L),
                        AccountNotificationType.ADMIN_DIRECT_NOTIFICATION,
                        9999L,
                        NOW.plusSeconds(1),
                    ),
                )
                holder.commit()
                assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo(45)
            }
            val remaining = notifications.findPage(AccountNotificationPageReadQuery(42, 0, 20, false, VISIBLE_AT))
            assertThat(remaining.totalElements).isEqualTo(1)
            assertThat(remaining.content.single().resourceId).isEqualTo(9999)
            assertThat(notifications.countUnread(42, VISIBLE_AT)).isEqualTo(1)
            assertThat(notifications.deleteAll(AccountNotificationDeleteAllCommand(42, NOW.plusMinutes(1)))).isEqualTo(1)
            assertThat(notifications.countUnread(42, VISIBLE_AT)).isZero()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun browserE2EWithDisposablePostgres() {
        assumeTrue(System.getenv("MATE_NOTIFICATION_BROWSER_E2E") == "true", "명시적으로 실행하는 실제 브라우저 연동 검증")
        val ready = Path.of("/private/tmp/mat254-notification-browser-ready.json")
        val done = Path.of("/private/tmp/mat254-notification-browser-done")
        Files.deleteIfExists(done)
        Files.writeString(ready, """{"port":$port,"ownCount":45,"otherCount":3,"unreadCount":30}""")
        try {
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(8)
            while (!Files.exists(done) && System.nanoTime() < deadline) Thread.sleep(100)
            assertThat(Files.exists(done)).describedAs("브라우저 선택 삭제·스크롤·전체 삭제 검증 완료 신호").isTrue()
            assertFinalDatabase()
        } finally {
            Files.deleteIfExists(ready)
            Files.deleteIfExists(done)
        }
    }

    private fun assertFinalDatabase() {
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM account_notifications WHERE account_id=42 AND deleted_at IS NOT NULL",
                Long::class.java,
            ),
        ).isEqualTo(45)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM account_notifications WHERE account_id=43 AND deleted_at IS NULL", Long::class.java),
        ).isEqualTo(3)
        assertThat(
            jdbc.update(
                "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,crea" +
                    "ted_at) VALUES (42,'ADMIN_DIRECT_NOTIFICATION',1,'browser-e2e:1',?) ON CONFLICT DO N" +
                    "OTHING",
                NOW,
            ),
        ).isZero()
        assertThat(notifications.countUnread(42, VISIBLE_AT)).isZero()
    }

    private fun request(
        method: String,
        path: String,
        body: String = "",
    ): HttpResponse<String> =
        http.send(
            HttpRequest
                .newBuilder(URI.create("http://localhost:$port$path"))
                .header("Authorization", "Bearer mat254-browser-e2e")
                .header("Content-Type", "application/json")
                .method(method, if (body.isEmpty()) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-10-22T00:00:00Z")
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000254")
    }
}

/** 야간 보류와 무관한 기존 검증에서 모든 저장 알림을 공개된 것으로 보는 조회 시각이다. */
private val VISIBLE_AT: OffsetDateTime = OffsetDateTime.parse("2999-01-01T00:00:00Z")
