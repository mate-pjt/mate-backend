package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationDeleteAllCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.service.adminnotification.AdminNotificationClaimService
import kr.co.mate.mate_api.application.service.adminnotification.AdminNotificationDeliveryService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.sql.Timestamp
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AdminNotificationTestClockConfiguration::class)
class AdminNotificationDeliveryIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var inbox: AccountNotificationPort

    @Autowired private lateinit var dispatches: AdminNotificationDispatchUseCase

    @Autowired private lateinit var claims: AdminNotificationClaimService

    @Autowired private lateinit var delivery: AdminNotificationDeliveryService

    @Autowired private lateinit var clock: AdminNotificationTestClock

    @MockitoSpyBean private lateinit var states: AdminNotificationDispatchStateWriter
    private lateinit var data: AdminNotificationTestFixture

    @BeforeEach
    fun reset() {
        data = AdminNotificationTestFixture(jdbc)
        data.reset()
        clock.current.set(data.now.toInstant())
    }

    @ParameterizedTest
    @ValueSource(ints = [199, 200, 201])
    fun deliver_batchBoundary_completesExactSnapshot(size: Int) {
        data.accounts(size)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val first = claims.claim(id, 20000)
        assertThat(first.accountIds).hasSize(minOf(size, 200))
        assertThat(data.count("account_notifications")).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM admin_notification_recipients WHERE status='PROCESSING' AND claim_token IS NOT NULL AND attempt_count=1",
                Long::class.java,
            ),
        ).isEqualTo(minOf(size, 200).toLong())
        assertThat(delivery.deliver(first)).isEqualTo(minOf(size, 200).toLong())
        if (size == 201) {
            val second = claims.claim(id, 20000)
            assertThat(second.accountIds).containsExactly(201)
            assertThat(delivery.deliver(second)).isEqualTo(1)
        }
        assertThat(data.count("account_notifications")).isEqualTo(size.toLong())
        assertThat(
            jdbc.queryForObject("SELECT status FROM admin_notification_dispatches WHERE id=?", String::class.java, id),
        ).isEqualTo("COMPLETED")
        assertThat(
            jdbc.queryForObject("SELECT delivered_count FROM admin_notification_dispatches WHERE id=?", Long::class.java, id),
        ).isEqualTo(size.toLong())
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM admin_notification_recipients r JOIN account_notifications n ON n.id=r.notification_id AND n.account_id=r.account_id AND n.resource_id=r.dispatch_id WHERE r.status='DELIVERED' AND n.type='ADMIN_DIRECT_NOTIFICATION' AND n.deduplication_key='ADMIN_DIRECT_NOTIFICATION:'||r.dispatch_id AND n.title_snapshot='검증 제목' AND n.body_snapshot='검증 본문' AND n.action_path_snapshot='/notices'",
                Long::class.java,
            ),
        ).isEqualTo(size.toLong())
        assertThat(delivery.deliver(first)).isZero()
        assertThat(delivery.fail(first)).isZero()
    }

    @Test
    fun deliver_atNight_holdsOnlyAccountsWithoutNightConsentUntilNineKst() {
        // 22:10 KST에 발송한다. 1번은 야간 미동의(설정 행 없음), 2번은 야간 수신 동의다.
        val night = OffsetDateTime.parse("2026-09-07T13:10:00Z")
        clock.current.set(night.toInstant())
        data.accounts(2)
        jdbc.update("INSERT INTO account_notification_settings(account_id, night_alerts_enabled) VALUES (2, true)")
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId

        assertThat(delivery.deliver(claims.claim(id, 20000))).isEqualTo(2)

        val availableAt =
            jdbc
                .queryForList("SELECT account_id, available_at, created_at FROM account_notifications ORDER BY account_id")
                .associate { (it["account_id"] as Number).toLong() to it }
        val created = { accountId: Long -> (availableAt.getValue(accountId)["created_at"] as Timestamp).toInstant() }
        val available = { accountId: Long -> (availableAt.getValue(accountId)["available_at"] as Timestamp).toInstant() }
        assertThat(available(1)).isEqualTo(OffsetDateTime.parse("2026-09-08T00:00:00Z").toInstant())
        assertThat(available(2)).isEqualTo(created(2))
        assertThat(created(1)).isEqualTo(night.toInstant())
    }

    @Test
    fun deliver_unicodeContentBoundary_roundTripsDispatchAndPersonalSnapshot() {
        data.account(1)
        val title = "😀".repeat(300)
        val body = "😀".repeat(5000)
        val path = "/" + "😀".repeat(999)
        val content =
            kr.co.mate.mate_api.domain.adminnotification
                .AdminNotificationContent(title, body, path)
        val id =
            dispatches
                .confirm(data.command().copy(content = content))
                .dispatch.summary.dispatchId
        val snapshot = jdbc.queryForMap("SELECT title,body,action_path FROM admin_notification_dispatches WHERE id=?", id)
        assertThat(snapshot["title"]).isEqualTo(title)
        assertThat(snapshot["body"]).isEqualTo(body)
        assertThat(snapshot["action_path"]).isEqualTo(path)
        assertThat(delivery.deliver(claims.claim(id, 20000))).isEqualTo(1)
        val notification =
            jdbc.queryForMap(
                "SELECT title_snapshot,body_snapshot,action_path_snapshot FROM account_notifications WHERE account_id=1",
            )
        assertThat(notification["title_snapshot"]).isEqualTo(title)
        assertThat(notification["body_snapshot"]).isEqualTo(body)
        assertThat(notification["action_path_snapshot"]).isEqualTo(path)
    }

    @Test
    fun deliver_afterNotificationAndRecipientWrites_failureRollsBackBOnly() {
        data.accounts(2)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val claim = claims.claim(id, 20000)
        var insertedInside = 0L
        var deliveredInside = 0L
        doAnswer {
            insertedInside = data.count("account_notifications")
            deliveredInside =
                jdbc.queryForObject("SELECT count(*) FROM admin_notification_recipients WHERE status='DELIVERED'", Long::class.java)!!
            throw IllegalStateException("synthetic-state-write-failure")
        }.`when`(states).refresh(
            anyLong(),
            anyLong(),
            anyLong(),
            any(OffsetDateTime::class.java) ?: data.now,
            any(AdminNotificationDbBudget::class.java) ?: AdminNotificationDbBudget(10000, 2000),
        )
        assertThatThrownBy { delivery.deliver(claim) }.isInstanceOf(IllegalStateException::class.java)
        assertThat(insertedInside).isEqualTo(2)
        assertThat(deliveredInside).isEqualTo(2)
        assertThat(data.count("account_notifications")).isZero()
        assertThat(jdbc.queryForList("SELECT status FROM admin_notification_recipients", String::class.java)).containsOnly("PROCESSING")
        assertThat(
            jdbc.queryForObject("SELECT delivered_count FROM admin_notification_dispatches WHERE id=?", Long::class.java, id),
        ).isZero()
        // C의 실제 writer를 복구한 뒤 별도 거래의 실패 기록만 남아야 한다.
        org.mockito.Mockito.reset(states)
        assertThat(delivery.fail(claim)).isEqualTo(2)
        assertThat(jdbc.queryForList("SELECT status FROM admin_notification_recipients", String::class.java)).containsOnly("RETRY_WAIT")
    }

    @ParameterizedTest
    @ValueSource(strings = ["type", "resource_id", "title_snapshot", "body_snapshot", "action_path_snapshot"])
    fun deliver_conflictingStoredEvent_rollsBackOtherRecipient(field: String) {
        data.accounts(2)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        existingNotification(id)
        val mutation =
            when (field) {
                "type" -> "type='BID_NOTICE_CORRECTED'"
                "resource_id" -> "resource_id=999"
                "action_path_snapshot" -> "action_path_snapshot=NULL"
                else -> "$field='불일치'"
            }
        jdbc.execute("UPDATE account_notifications SET $mutation")
        val before = data.rows("account_notifications")
        val claim = claims.claim(id, 20000)
        assertThatThrownBy { delivery.deliver(claim) }.isInstanceOf(IllegalStateException::class.java)
        assertThat(data.rows("account_notifications")).isEqualTo(before)
        assertThat(jdbc.queryForList("SELECT status FROM admin_notification_recipients", String::class.java)).containsOnly("PROCESSING")
        assertThat(
            jdbc.queryForObject("SELECT delivered_count FROM admin_notification_dispatches WHERE id=?", Long::class.java, id),
        ).isZero()
    }

    @Test
    fun deliver_identicalReadEvent_preservesIdentityContentAndReadTime() {
        data.account(1)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        existingNotification(id)
        val before = data.rows("account_notifications")
        val claim = claims.claim(id, 20000)
        assertThat(delivery.deliver(claim)).isEqualTo(1)
        assertThat(data.rows("account_notifications")).isEqualTo(before)
        assertThat(delivery.fail(claim)).isZero()
        assertThat(data.rows("account_notifications")).isEqualTo(before)
    }

    @Test
    fun deliver_commitSucceededButResponseFailed_lateFailureCannotUndoDelivery() {
        data.accounts(2)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val claim = claims.claim(id, 20000)
        var committed = false
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                object : org.springframework.transaction.support.TransactionSynchronization {
                    override fun afterCommit() {
                        committed = true
                        throw IllegalStateException("synthetic-B-after-commit")
                    }
                },
            )
            result
        }.`when`(states).refresh(
            anyLong(),
            anyLong(),
            anyLong(),
            any(OffsetDateTime::class.java) ?: data.now,
            any(AdminNotificationDbBudget::class.java) ?: AdminNotificationDbBudget(10000, 2000),
        )
        assertThatThrownBy { delivery.deliver(claim) }.isInstanceOf(IllegalStateException::class.java)
        assertThat(committed).isTrue()
        assertThat(data.count("account_notifications")).isEqualTo(2)
        assertThat(jdbc.queryForList("SELECT status FROM admin_notification_recipients", String::class.java)).containsOnly("DELIVERED")
        org.mockito.Mockito.reset(states)
        jdbc.update("UPDATE account_notifications SET read_at=? WHERE account_id=1", data.now)
        val notifications = data.rows("account_notifications")
        val recipients = data.rows("admin_notification_recipients")
        val dispatchRows = data.rows("admin_notification_dispatches")
        assertThat(delivery.fail(claim)).isZero()
        assertThat(delivery.deliver(claim)).isZero()
        assertThat(data.rows("account_notifications")).isEqualTo(notifications)
        assertThat(data.rows("admin_notification_recipients")).isEqualTo(recipients)
        assertThat(data.rows("admin_notification_dispatches")).isEqualTo(dispatchRows)
    }

    @Test
    fun deliver_beforeRecipientUpdate_notificationInsertRollsBackWithFailure() {
        data.accounts(2)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val claim = claims.claim(id, 20000)
        // sequence 관측은 rollback되지 않는다. 원문 SQL/cause 출력 없이 B 내부 INSERT2/완료0 경계를 확인한다.
        jdbc.execute("CREATE SEQUENCE synthetic_g5_insert_observed")
        try {
            jdbc.execute(
                """
                CREATE FUNCTION synthetic_g5_fail_recipient() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
                BEGIN
                    IF NEW.status='DELIVERED' THEN
                        IF (SELECT count(*) FROM account_notifications)=2 AND
                           (SELECT count(*) FROM admin_notification_recipients WHERE status='DELIVERED')=0 THEN
                            PERFORM nextval('synthetic_g5_insert_observed');
                        END IF;
                        RAISE EXCEPTION 'synthetic-g5-before-recipient';
                    END IF;
                    RETURN NEW;
                END ${'$'}${'$'}
                """.trimIndent(),
            )
            jdbc.execute(
                "CREATE TRIGGER synthetic_g5_failure BEFORE UPDATE ON admin_notification_recipients FOR EACH ROW EXECUTE FUNCTION synthetic_g5_fail_recipient()",
            )
            assertThatThrownBy { delivery.deliver(claim) }.isInstanceOf(kr.co.mate.mate_api.global.exception.MateException::class.java)
            assertThat(jdbc.queryForObject("SELECT is_called FROM synthetic_g5_insert_observed", Boolean::class.java)).isTrue()
            assertThat(data.count("account_notifications")).isZero()
            assertThat(jdbc.queryForList("SELECT status FROM admin_notification_recipients", String::class.java)).containsOnly("PROCESSING")
            assertThat(
                jdbc.queryForObject("SELECT delivered_count FROM admin_notification_dispatches WHERE id=?", Long::class.java, id),
            ).isZero()
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS synthetic_g5_failure ON admin_notification_recipients")
            jdbc.execute("DROP FUNCTION IF EXISTS synthetic_g5_fail_recipient()")
            jdbc.execute("DROP SEQUENCE synthetic_g5_insert_observed")
        }
        assertThat(delivery.fail(claim)).isEqualTo(2)
        assertThat(jdbc.queryForList("SELECT status FROM admin_notification_recipients", String::class.java)).containsOnly("RETRY_WAIT")
    }

    @Test
    fun deliver_deletedEvent_preservesTombstoneAndRecipientForeignKey() {
        data.account(1)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        existingNotification(id)
        assertThat(inbox.deleteAll(AccountNotificationDeleteAllCommand(1, data.now))).isEqualTo(1)
        val before = data.rows("account_notifications")
        val claim = claims.claim(id, 20000)
        assertThat(delivery.deliver(claim)).isEqualTo(1)
        assertThat(data.rows("account_notifications")).isEqualTo(before)
        assertThat(inbox.countUnread(1, VISIBLE_AT)).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM admin_notification_recipients r JOIN account_notifications n ON r.notification_id=n.id WHERE r.status='DELIVERED' AND n.deleted_at IS NOT NULL",
                Long::class.java,
            ),
        ).isEqualTo(1)
    }

    private fun existingNotification(dispatch: Long) {
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,title_snapshot,body_snapshot,action_path_snapshot,created_at,read_at) VALUES (1,'ADMIN_DIRECT_NOTIFICATION',?,?,'검증 제목','검증 본문','/notices',?,?)",
            dispatch,
            "ADMIN_DIRECT_NOTIFICATION:$dispatch",
            data.now.minusSeconds(10),
            data.now.minusSeconds(5),
        )
    }
}

/** 야간 보류와 무관한 기존 검증에서 모든 저장 알림을 공개된 것으로 보는 조회 시각이다. */
private val VISIBLE_AT: OffsetDateTime = OffsetDateTime.parse("2999-01-01T00:00:00Z")
