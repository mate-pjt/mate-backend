package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.notification.ReleaseHeldAccountNotificationsUseCase
import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSettingUseCase
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationDeleteAllCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationMarkReadCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadQuery
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.postgresql.PGConnection
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.sql.Connection
import java.time.OffsetDateTime

/** 야간 수신 미동의 계정의 야간 알림이 다음 09:00 KST까지 숨겨지고, 공개될 때 한 번만 신호를 받는지 실제 DB로 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class NightAlertHoldIntegrationTest {
    @Autowired
    private lateinit var port: AccountNotificationPort

    @Autowired
    private lateinit var release: ReleaseHeldAccountNotificationsUseCase

    @Autowired
    private lateinit var settings: NotificationSettingUseCase

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private lateinit var listener: Connection
    private var accountId = 0L

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE account_notifications, account_notification_settings, accounts RESTART IDENTITY CASCADE")
        accountId = insertAccount("night@example.com")
        listener = requireNotNull(jdbc.dataSource).connection
        listener.createStatement().use { it.execute("LISTEN mate_account_notification_changed") }
    }

    @AfterEach
    fun tearDown() {
        listener.close()
    }

    @Test
    fun `미동의 계정의 야간 알림은 09시 전까지 목록·미확인 수·읽음·삭제 대상이 아니고 09시부터 보인다`() {
        insert(accountId, 1, NIGHT)
        val id = requireNotNull(jdbc.queryForObject("SELECT id FROM account_notifications", Long::class.java))

        val beforeRelease = RELEASE.minusSeconds(1)
        assertThat(port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false, beforeRelease)).totalElements).isZero()
        assertThat(port.countUnread(accountId, beforeRelease)).isZero()
        assertThat(port.findById(id, beforeRelease)).isNull()
        assertThat(port.markRead(AccountNotificationMarkReadCommand(id, accountId, beforeRelease))).isFalse()
        assertThat(port.deleteAll(AccountNotificationDeleteAllCommand(accountId, beforeRelease))).isZero()
        assertNoSignal()

        assertThat(port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false, RELEASE)).content.map { it.id })
            .containsExactly(id)
        assertThat(port.countUnread(accountId, RELEASE)).isEqualTo(1)
        assertThat(port.findById(id, RELEASE)?.createdAt?.toInstant()).isEqualTo(NIGHT.toInstant())
    }

    @Test
    fun `낮 알림과 동의 계정의 야간 알림은 보류하지 않고 바로 신호를 보낸다`() {
        val agreed = insertAccount("agreed@example.com")
        settings.change(agreed, null, true)
        insert(accountId, 1, DAY)
        assertSignals(accountId)
        insert(agreed, 2, NIGHT)
        assertSignals(agreed)

        assertThat(port.countUnread(accountId, DAY)).isEqualTo(1)
        assertThat(port.countUnread(agreed, NIGHT)).isEqualTo(1)
    }

    @Test
    fun `마감 알림 저장 경로는 공개 시각을 주지 않으므로 야간에도 보류하지 않는다`() {
        // 마감 알림 일괄 저장(BidDeadlineReminderBulkWriter)과 같은 열만 지정해 저장한다.
        jdbc.update(
            "INSERT INTO account_notifications (account_id, type, resource_id, deduplication_key, title_snapshot, body_snapshot, " +
                "action_path_snapshot, created_at) VALUES (?, 'BID_NOTICE_DEADLINE_REMINDER', 1, 'deadline:1', 't', 'b', '/x', ?)",
            accountId,
            NIGHT,
        )

        assertSignals(accountId)
        assertThat(port.countUnread(accountId, NIGHT)).isEqualTo(1)
    }

    @Test
    fun `야간 수신에 동의하면 그 계정의 보류 알림만 즉시 보이고 신호를 한 번 보낸다`() {
        val other = insertAccount("other@example.com")
        insert(accountId, 1, NIGHT)
        insert(accountId, 2, NIGHT.plusMinutes(1))
        insert(other, 3, NIGHT)
        assertNoSignal()

        settings.change(accountId, null, true)

        assertSignals(accountId)
        assertThat(port.countUnread(accountId, NIGHT.plusMinutes(2))).isEqualTo(2)
        assertThat(port.countUnread(other, NIGHT.plusMinutes(2))).isZero()
    }

    @Test
    fun `공개 시각이 지난 보류 알림은 공개 처리에서 계정마다 한 번만 신호를 보내고 다시 처리하지 않는다`() {
        val other = insertAccount("other@example.com")
        insert(accountId, 1, NIGHT)
        insert(accountId, 2, NIGHT.plusMinutes(1))
        insert(other, 3, NIGHT)
        assertNoSignal()

        // 09:00 1초 전에는 아무것도 공개하지 않고, 09:00 정각에 모두 공개한다.
        assertThat(port.releaseDueHeld(RELEASE.minusSeconds(1))).isZero()
        assertNoSignal()
        assertThat(port.releaseDueHeld(RELEASE)).isEqualTo(3)
        assertSignals(accountId, other)

        // 재시도(같은 시각 재호출과 스케줄러 경로)는 이미 공개한 알림을 다시 처리하지 않는다.
        assertThat(port.releaseDueHeld(RELEASE)).isZero()
        assertThat(release.releaseDue()).isZero()
        assertNoSignal()
    }

    private fun insert(
        account: Long,
        resourceId: Long,
        createdAt: OffsetDateTime,
    ) = port.insert(
        AccountNotificationInsertCommand(setOf(account), AccountNotificationType.COMPANY_MERGE_REQUEST_RECEIVED, resourceId, createdAt),
    )

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbc.queryForObject("INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id", Long::class.java, email),
        )

    private fun assertSignals(vararg accountIds: Long) {
        val received =
            listener
                .unwrap(PGConnection::class.java)
                .getNotifications(2_000)
                .orEmpty()
                .map { it.parameter }
        assertThat(received).containsExactlyInAnyOrderElementsOf(accountIds.map { it.toString() })
    }

    private fun assertNoSignal() {
        assertThat(listener.unwrap(PGConnection::class.java).getNotifications(250).orEmpty()).isEmpty()
    }

    private companion object {
        val NIGHT: OffsetDateTime = OffsetDateTime.parse("2026-08-30T22:00:00+09:00")
        val RELEASE: OffsetDateTime = OffsetDateTime.parse("2026-08-31T09:00:00+09:00")
        val DAY: OffsetDateTime = OffsetDateTime.parse("2026-08-30T15:00:00+09:00")
    }
}
