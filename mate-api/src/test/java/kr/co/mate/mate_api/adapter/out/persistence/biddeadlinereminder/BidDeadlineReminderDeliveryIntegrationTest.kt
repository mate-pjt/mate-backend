package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.ProcessBidDeadlineRemindersUseCase
import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSetting
import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSettingUseCase
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderCandidateQueryService
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderDeliveryService
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderTransactions
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.sql.DataSource

@SpringBootTest(properties = ["mate.bid-deadline-reminder.scheduler-enabled=false"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, ReminderClockConfiguration::class)
class BidDeadlineReminderDeliveryIntegrationTest {
    @Autowired private lateinit var dataSource: DataSource

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var process: ProcessBidDeadlineRemindersUseCase

    @Autowired private lateinit var settings: NotificationSettingUseCase

    @Autowired private lateinit var queries: BidDeadlineReminderCandidateQueryService

    @Autowired private lateinit var delivery: BidDeadlineReminderDeliveryService

    @Autowired private lateinit var transactions: BidDeadlineReminderTransactions

    @Autowired private lateinit var sql: BidDeadlineReminderSqlExecutor

    @Autowired private lateinit var clock: ReminderMutableClock

    private val now = OffsetDateTime.parse("2026-09-05T12:00:00Z")

    @BeforeEach
    fun reset() {
        clock.current.set(now.toInstant())
        jdbc.execute(
            "TRUNCATE bid_deadline_reminder_deliveries, account_notifications, account_bid_notice_alerts, bid_notice_user_publications, bid_notices, accounts, bid_deadline_reminder_rules RESTART IDENTITY CASCADE",
        )
    }

    @Test
    fun `recipient keyset reaches beyond 200 and each overdue interval commits once`() {
        rule(30)
        rule(60)
        val notice = notice(1)
        recipients(notice, 201)
        val candidate = requireNotNull(queries.next(null, 10000))
        val first = queries.recipients(candidate, null, 10000)
        assertThat(first).hasSize(200)
        assertThat(first.map { it.accountId }).isNotEqualTo(first.map { it.accountId }.sorted())
        val second = queries.recipients(candidate, first.last(), 10000)
        assertThat(second).hasSize(1)
        assertThat((first + second).map { it.accountId }.toSet()).hasSize(201)

        val result = process.processDue()
        assertThat(result.createdNotifications).isEqualTo(402)
        assertThat(result.failedBatches).isZero()
        assertThat(result.checkedCandidates).isEqualTo(2)
        assertThat(count("bid_deadline_reminder_deliveries")).isEqualTo(402)
        assertThat(process.processDue().createdNotifications).isZero()
        val body = jdbc.queryForObject("SELECT body_snapshot FROM account_notifications LIMIT 1", String::class.java)!!
        assertThat(body).contains("2026-09-05T21:10:00+09:00", "알림 기준:").doesNotContain("남음")
    }

    @Test
    fun `계정별 설정은 기본값과 부분 변경을 실제 저장에서 보존한다`() {
        rule(30)
        val notice = notice(1)
        recipients(notice, 2)
        val candidate = requireNotNull(queries.next(null, 10000))
        val accounts = queries.recipients(candidate, null, 10000).map { it.accountId }
        val first = accounts.first()
        val second = accounts.last()
        assertThat(settings.get(first)).isEqualTo(NotificationSetting(true, false))
        assertThat(settings.get(second)).isEqualTo(NotificationSetting(true, false))
        val detailOff = NotificationSetting(false, false, detailAlertsChangedAt = now)
        assertThat(settings.change(first, false, null)).isEqualTo(detailOff)
        assertThat(settings.get(first)).isEqualTo(detailOff)
        clock.current.set(now.plusMinutes(1).toInstant())
        val subscribed = NotificationSetting(false, true, now, now.plusMinutes(1))
        assertThat(settings.change(first, false, true)).isEqualTo(subscribed)
        clock.current.set(now.plusMinutes(2).toInstant())
        assertThat(settings.change(first, false, true)).isEqualTo(subscribed)
        assertThat(settings.get(first)).isEqualTo(subscribed)
        assertThat(settings.get(second)).isEqualTo(NotificationSetting(true, false))
        settings.change(first, true, null)
        assertThat(settings.get(first)).isEqualTo(NotificationSetting(true, true, now.plusMinutes(2), now.plusMinutes(1)))

        // 이전에 저장된 행은 공용 갱신 시각을 상세·야간 변경 시각으로 사용하지 않는다.
        jdbc.update("INSERT INTO account_notification_settings(account_id, detail_alerts_enabled) VALUES (?, false)", second)
        assertThat(settings.get(second)).isEqualTo(NotificationSetting(false, false))
        settings.change(second, null, true)
        assertThat(settings.get(second)).isEqualTo(NotificationSetting(false, true, nightAlertsChangedAt = now.plusMinutes(2)))
    }

    @Test
    fun `상세 알림 설정은 후보와 최종 전달에서 현재 값을 확인한다`() {
        rule(30)
        val notice = notice(1)
        recipients(notice, 2)
        val candidate = requireNotNull(queries.next(null, 10000))
        val page = queries.recipients(candidate, null, 10000)
        assertThat(page).hasSize(2)
        jdbc.update(
            "INSERT INTO account_notification_settings(account_id, detail_alerts_enabled) VALUES (?, false)",
            page
                .first()
                .accountId,
        )
        assertThat(queries.recipients(candidate, null, 10000)).hasSize(1)
        val delivered = delivery.deliver(candidate, page, 10000)
        assertThat(delivered.inserted).isEqualTo(1)
        assertThat(delivered.excluded).isEqualTo(1)
        assertThat(count("account_notifications")).isEqualTo(1)
        assertThat(count("bid_deadline_reminder_deliveries")).isEqualTo(1)
        jdbc.update("INSERT INTO account_notification_settings(account_id, detail_alerts_enabled) VALUES (?, false)", page.last().accountId)
        assertThat(queries.next(null, 10000)).isNull()
    }

    @Test
    fun `same selected candidate is an exact linked duplicate after commit`() {
        rule(30)
        recipients(notice(1), 2)
        val candidate = requireNotNull(queries.next(null, 10000))
        val page = queries.recipients(candidate, null, 10000)
        assertThat(delivery.deliver(candidate, page, 10000).inserted).isEqualTo(2)
        assertThat(delivery.deliver(candidate, page, 10000).inserted).isZero()
        assertThat(count("account_notifications")).isEqualTo(2)
        assertThat(count("bid_deadline_reminder_deliveries")).isEqualTo(2)
    }

    @Test
    fun `delivery insert failure rolls notifications back then next candidate commits and next run retries`() {
        rule(30)
        val bad = notice(1)
        val good = notice(2, 11)
        recipients(bad, 2)
        jdbc.update(
            "INSERT INTO account_bid_notice_alerts(account_id,bid_notice_id,registered_at,created_at,updated_at) SELECT id,?,?,?,? FROM accounts",
            good,
            now.minusDays(1),
            now.minusDays(2),
            now,
        )
        // 신규 알림 INSERT 다음 전달 INSERT에서만 실패시키는 DB 제약으로 실제 롤백 경계를 확인한다.
        jdbc.execute("ALTER TABLE bid_deadline_reminder_deliveries ADD CONSTRAINT focused_delivery_failure CHECK (bid_notice_id <> $bad)")
        try {
            val result = process.processDue()
            assertThat(result.createdNotifications).isEqualTo(2)
            assertThat(result.failedBatches).isEqualTo(1)
            assertThat(count("account_notifications")).isEqualTo(2)
            assertThat(count("bid_deadline_reminder_deliveries")).isEqualTo(2)
            assertThat(
                jdbc.queryForObject("SELECT count(*) FROM account_notifications WHERE resource_id = ?", Int::class.java, bad),
            ).isZero()
        } finally {
            jdbc.execute("ALTER TABLE bid_deadline_reminder_deliveries DROP CONSTRAINT focused_delivery_failure")
        }
        assertThat(process.processDue().createdNotifications).isEqualTo(2)
        assertThat(count("account_notifications")).isEqualTo(4)
        assertThat(count("bid_deadline_reminder_deliveries")).isEqualTo(4)
    }

    @Test
    fun `scheduled equality agrees across candidate recipient and locked recheck but deadline excludes`() {
        val scheduled = now.minusMinutes(20)
        rule(30, scheduled)
        val notice = notice(1, 10, scheduled)
        recipients(notice, 2)
        jdbc.update("UPDATE account_bid_notice_alerts SET registered_at = ?", scheduled)
        val candidate = requireNotNull(queries.next(null, 10000))
        val page = queries.recipients(candidate, null, 10000)
        assertThat(page).hasSize(2)
        jdbc.update(
            "UPDATE account_bid_notice_alerts SET registered_at = ? WHERE account_id = ?",
            scheduled.plusNanos(1000),
            page.first().accountId,
        )
        assertThat(queries.recipients(candidate, null, 10000)).hasSize(1)
        val delivered = delivery.deliver(candidate, page, 10000)
        assertThat(delivered.inserted).isEqualTo(1)
        assertThat(delivered.excluded).isEqualTo(1)
        clock.current.set(candidate.deadline.toInstant())
        assertThat(queries.next(null, 10000)).isNull()
        assertThat(queries.recipients(candidate, null, 10000)).isEmpty()
        assertThat(delivery.deliver(candidate, page, 10000).continueCandidate).isFalse()
    }

    @Test
    fun `null basis excludes at each read boundary and locked recheck`() {
        rule(30)
        val notice = notice(1)
        recipients(notice, 1)
        val candidate = requireNotNull(queries.next(null, 10000))
        val page = queries.recipients(candidate, null, 10000)
        jdbc.update("UPDATE bid_notices SET deadline_reminder_eligible_from = NULL WHERE id = ?", notice)
        assertThat(queries.next(null, 10000)).isNull()
        assertThat(queries.recipients(candidate, null, 10000)).isEmpty()
        assertThat(delivery.deliver(candidate, page, 10000).continueCandidate).isFalse()
        assertThat(count("account_notifications")).isZero()
    }

    @Test
    fun `local SQL timeout settings are restored on the same pooled connection`() {
        val query =
            "SELECT pg_backend_pid() AS pid, current_setting('statement_timeout') AS statement, " +
                "current_setting('lock_timeout') AS lock"
        val before = jdbc.queryForMap(query)
        val inside = transactions.execute(true, 10000) { budget -> sql.fetch(budget, query).first().intoMap() }
        val after = jdbc.queryForMap(query)
        assertThat(inside["pid"]).isEqualTo(before["pid"])
        assertThat(after).isEqualTo(before)
        assertThat(inside["statement"]).isNotEqualTo(before["statement"])
        assertThat(inside["lock"]).isNotEqualTo(before["lock"])
    }

    @Test
    fun `Clock is read after actual PostgreSQL notice lock wait`() {
        rule(30)
        val notice = notice(1)
        recipients(notice, 1)
        val candidate = requireNotNull(queries.next(null, 10000))
        val page = queries.recipients(candidate, null, 10000)
        val executor = Executors.newSingleThreadExecutor()
        try {
            dataSource.connection.use { holder ->
                holder.autoCommit = false
                try {
                    val pid =
                        holder.createStatement().use { statement ->
                            statement.executeQuery("SELECT pg_backend_pid() FROM bid_notices WHERE id = $notice FOR UPDATE").use { rows ->
                                check(rows.next())
                                rows.getInt(1)
                            }
                        }
                    val future =
                        executor.submit<kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderBatchResult> {
                            delivery.deliver(candidate, page, 10000)
                        }
                    val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500)
                    var blocked = false
                    while (!blocked && System.nanoTime() < until) {
                        blocked =
                            jdbc.queryForObject(
                                "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                                Boolean::class.java,
                                pid,
                            ) ==
                            true
                    }
                    assertThat(blocked).isTrue()
                    clock.current.set(candidate.deadline.toInstant())
                    holder.rollback()
                    assertThat(future.get(5, TimeUnit.SECONDS).continueCandidate).isFalse()
                    assertThat(count("account_notifications")).isZero()
                } finally {
                    holder.rollback()
                }
            }
        } finally {
            executor.shutdown()
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue()
        }
    }

    private fun rule(
        minutes: Int,
        effective: OffsetDateTime = now.minusDays(1),
    ): Long =
        jdbc.queryForObject(
            "INSERT INTO bid_deadline_reminder_rules(interval_value,interval_unit,offset_minutes,effective_from,created_at,updated_at,created_by_principal,updated_by_principal) VALUES (?,'MINUTE',?,?,?,?,'focused','focused') RETURNING id",
            Long::class.java,
            minutes,
            minutes,
            effective,
            effective,
            effective,
        )!!

    private fun notice(
        number: Int,
        remaining: Long = 10,
        basis: OffsetDateTime = now.minusDays(1),
    ): Long {
        val id =
            jdbc.queryForObject(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,bid_end_date,deadline_reminder_eligible_from) VALUES (?,'00','한글 공고','CONSTRUCTION','NORMAL',?,?) RETURNING id",
                Long::class.java,
                "FOCUSED-$number",
                now.plusMinutes(remaining),
                basis,
            )!!
        jdbc.update("INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?)", id, now.minusDays(1))
        return id
    }

    private fun recipients(
        notice: Long,
        size: Int,
    ) {
        jdbc.update(
            "INSERT INTO accounts(email,status) SELECT 'focused-' || n || '@example.com','ACTIVE' FROM generate_series(1,?) n",
            size,
        )
        jdbc.update(
            "INSERT INTO account_bid_notice_alerts(account_id,bid_notice_id,registered_at,created_at,updated_at) SELECT id,?,?::timestamptz - id * interval '1 millisecond',?,? FROM accounts",
            notice,
            now.minusDays(1),
            now.minusDays(2),
            now,
        )
    }

    private fun count(table: String): Int = jdbc.queryForObject("SELECT count(*) FROM $table", Int::class.java)!!
}

@TestConfiguration
class ReminderClockConfiguration {
    @Bean
    @Primary
    fun reminderClock(): ReminderMutableClock = ReminderMutableClock()
}

class ReminderMutableClock : Clock() {
    val current = AtomicReference(Instant.parse("2026-09-05T12:00:00Z"))

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)

    override fun instant(): Instant = current.get()
}
