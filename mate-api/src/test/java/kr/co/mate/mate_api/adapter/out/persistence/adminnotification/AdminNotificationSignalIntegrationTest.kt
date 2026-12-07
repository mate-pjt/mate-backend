package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationMarkReadCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadQuery
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.service.adminnotification.AdminNotificationClaimService
import kr.co.mate.mate_api.application.service.adminnotification.AdminNotificationDeliveryService
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doAnswer
import org.postgresql.PGConnection
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AdminNotificationTestClockConfiguration::class)
class AdminNotificationSignalIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dispatches: AdminNotificationDispatchUseCase

    @Autowired private lateinit var claims: AdminNotificationClaimService

    @Autowired private lateinit var delivery: AdminNotificationDeliveryService

    @Autowired private lateinit var notifications: AccountNotificationPort

    @Autowired private lateinit var clock: AdminNotificationTestClock

    @MockitoSpyBean private lateinit var states: AdminNotificationDispatchStateWriter
    private lateinit var data: AdminNotificationTestFixture

    @BeforeEach
    fun prepare() {
        data = AdminNotificationTestFixture(jdbc)
        data.reset()
        data.accounts(2)
        clock.current.set(data.now.toInstant())
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun notify_deliverySignalsOnlyAfterCommitAndFirstRead(rollback: Boolean) {
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val claim = claims.claim(id, 20000)
        val written = CountDownLatch(1)
        val release = CountDownLatch(1)
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            written.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            if (rollback) throw IllegalStateException("synthetic-signal-rollback")
            result
        }.`when`(states).refresh(
            anyLong(),
            anyLong(),
            anyLong(),
            any(OffsetDateTime::class.java) ?: data.now,
            any(AdminNotificationDbBudget::class.java) ?: AdminNotificationDbBudget(10000, 2000),
        )
        val pool = Executors.newSingleThreadExecutor()
        jdbc.dataSource!!.connection.use { listener ->
            listener.createStatement().use { it.execute("LISTEN mate_account_notification_changed") }
            val pg = listener.unwrap(PGConnection::class.java)
            try {
                val result = pool.submit<Result<Long>> { runCatching { delivery.deliver(claim) } }
                assertThat(written.await(5, TimeUnit.SECONDS)).isTrue()
                assertThat(pg.getNotifications(100).orEmpty()).isEmpty()
                release.countDown()
                val delivered = result.get(5, TimeUnit.SECONDS)
                if (rollback) {
                    assertThat(delivered.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
                    assertThat(data.count("account_notifications")).isZero()
                    assertThat(pg.getNotifications(200).orEmpty()).isEmpty()
                } else {
                    assertThat(delivered.getOrThrow()).isEqualTo(2)
                    val payloads = mutableSetOf<String>()
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                    while (payloads.size < 2 && System.nanoTime() < deadline) {
                        pg.getNotifications(100).orEmpty().forEach { event ->
                            assertThat(event.name).isEqualTo("mate_account_notification_changed")
                            payloads.add(event.parameter)
                        }
                    }
                    // 같은 거래의 동일 payload 병합을 허용하며 신호 수=N이라는 보장을 추가하지 않는다.
                    assertThat(payloads).containsExactlyInAnyOrder("1", "2")
                    assertThat(delivery.deliver(claim)).isZero()
                    assertThat(pg.getNotifications(100).orEmpty()).isEmpty()
                    val notification =
                        notifications
                            .findPage(
                                AccountNotificationPageReadQuery(1, 0, 20, false, VISIBLE_AT),
                            ).content
                            .single()
                    assertThat(notifications.markRead(AccountNotificationMarkReadCommand(notification.id, 2, data.now))).isFalse()
                    assertThat(pg.getNotifications(100).orEmpty()).isEmpty()
                    assertThat(notifications.markRead(AccountNotificationMarkReadCommand(notification.id, 1, data.now))).isTrue()
                    assertThat(
                        pg
                            .getNotifications(1000)
                            .orEmpty()
                            .map { it.parameter }
                            .toSet(),
                    ).containsExactly("1")
                    assertThat(
                        notifications.markRead(AccountNotificationMarkReadCommand(notification.id, 1, data.now.plusSeconds(1))),
                    ).isFalse()
                    assertThat(pg.getNotifications(100).orEmpty()).isEmpty()
                    assertThat(notifications.findById(notification.id, VISIBLE_AT)!!.readAt).isEqualTo(data.now)
                }
            } finally {
                release.countDown()
                pool.shutdown()
                assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
            }
        }
    }

    @Test
    fun existingPort_newTypeDedupAndReadSnapshots_keepOriginalAndSeparateEvents() {
        val command =
            AccountNotificationInsertCommand(
                setOf(1),
                AccountNotificationType.ADMIN_DIRECT_NOTIFICATION,
                181,
                data.now,
                titleSnapshot = "제목",
                bodySnapshot = "본문",
                actionPathSnapshot = "/notices",
            )
        notifications.insert(command)
        val original = notifications.findPage(AccountNotificationPageReadQuery(1, 0, 20, false, VISIBLE_AT)).content.single()
        assertThat(original.type).isEqualTo(AccountNotificationType.ADMIN_DIRECT_NOTIFICATION)
        assertThat(original.resourceId).isEqualTo(181)
        assertThat(notifications.markRead(AccountNotificationMarkReadCommand(original.id, 1, data.now))).isTrue()
        val read = notifications.findById(original.id, VISIBLE_AT)
        notifications.insert(command.copy(titleSnapshot = "바뀐제목", bodySnapshot = "바뀐본문", createdAt = data.now.plusDays(1)))
        assertThat(notifications.findById(original.id, VISIBLE_AT)).isEqualTo(read)
        assertThat(notifications.countUnread(1, VISIBLE_AT)).isZero()
        notifications.insert(command.copy(deduplicationKey = "ADMIN_DIRECT_NOTIFICATION:181:second"))
        assertThat(notifications.findPage(AccountNotificationPageReadQuery(1, 0, 20, false, VISIBLE_AT)).totalElements).isEqualTo(2)
        assertThat(notifications.countUnread(1, VISIBLE_AT)).isEqualTo(1)
        assertThat(notifications.countUnread(2, VISIBLE_AT)).isZero()
    }
}

/** 야간 보류와 무관한 기존 검증에서 모든 저장 알림을 공개된 것으로 보는 조회 시각이다. */
private val VISIBLE_AT: OffsetDateTime = OffsetDateTime.parse("2999-01-01T00:00:00Z")
