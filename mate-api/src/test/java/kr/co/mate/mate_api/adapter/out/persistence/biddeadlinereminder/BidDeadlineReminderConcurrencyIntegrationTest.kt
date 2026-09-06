package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderBatchResult
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderCandidateQueryService
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderDeliveryService
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderTransactions
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import javax.sql.DataSource

@SpringBootTest(properties = ["mate.bid-deadline-reminder.scheduler-enabled=false"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, ReminderClockConfiguration::class)
class BidDeadlineReminderConcurrencyIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dataSource: DataSource

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var clock: ReminderMutableClock

    @Autowired private lateinit var queries: BidDeadlineReminderCandidateQueryService

    @Autowired private lateinit var delivery: BidDeadlineReminderDeliveryService

    @Autowired private lateinit var transactions: BidDeadlineReminderTransactions
    private lateinit var data: ReminderTestData

    @BeforeEach
    fun reset() {
        data = ReminderTestData(jdbc)
        data.reset()
        clock.current.set(data.now.toInstant())
    }

    @ParameterizedTest
    @ValueSource(strings = ["account", "rule", "notice", "alert"])
    fun delivery_eachActualLockWait_precedesClockAndRechecksCommittedChange(stage: String) {
        val rule = data.rule(30)
        val notice = data.notice()
        data.accounts(1)
        data.follow(1, notice)
        val candidate = queries.next(null, 10000)!!
        val page = queries.recipients(candidate, null, 10000)
        val observed = ObservedDelivery()
        val lock =
            when (stage) {
                "account" -> "SELECT id FROM accounts WHERE id=1 FOR UPDATE"
                "rule" -> "SELECT id FROM bid_deadline_reminder_rules WHERE id=$rule FOR UPDATE"
                "notice" -> "SELECT id FROM bid_notices WHERE id=$notice FOR UPDATE"
                else -> "SELECT account_id FROM account_bid_notice_alerts WHERE account_id=1 AND bid_notice_id=$notice FOR UPDATE"
            }
        val executor = Executors.newSingleThreadExecutor()
        try {
            dataSource.connection.use { holder ->
                holder.autoCommit = false
                try {
                    holder.createStatement().use { it.executeQuery(lock).close() }
                    val holderPid =
                        holder.createStatement().use { statement ->
                            statement.executeQuery("SELECT pg_backend_pid()").use {
                                it.next()
                                it.getInt(1)
                            }
                        }
                    val future = executor.submit<BidDeadlineReminderBatchResult> { observed.service.deliver(candidate, page, 10000) }
                    awaitBlocking(observed.pid, holderPid)
                    val order = listOf("account", "rule", "notice", "alert")
                    assertThat(observed.events).containsExactlyElementsOf(order.take(order.indexOf(stage) + 1))
                    // 모든 잠금이 끝나기 전 Clock을 읽지 않았음을 실제 대기 상태와 함께 확인한다.
                    val mutation =
                        when (stage) {
                            "account" -> "UPDATE account_bid_notice_alerts SET registered_at=updated_at WHERE account_id=1"
                            "rule" -> "UPDATE bid_deadline_reminder_rules SET revision=revision+1,deleted_at=updated_at WHERE id=$rule"
                            "notice" -> "UPDATE bid_notices SET bid_end_date=bid_end_date+interval '1 hour' WHERE id=$notice"
                            else -> "UPDATE account_bid_notice_alerts SET disabled_at=updated_at WHERE account_id=1"
                        }
                    holder.createStatement().use { it.executeUpdate(mutation) }
                    holder.commit()
                    val result = future.get(5, TimeUnit.SECONDS)
                    assertThat(result.inserted).isZero()
                    assertThat(result.excluded).isOne()
                    assertThat(result.continueCandidate).isEqualTo(stage == "account" || stage == "alert")
                    assertThat(observed.events).containsExactly("account", "rule", "notice", "alert", "clock")
                    assertThat(data.count("account_notifications")).isZero()
                    assertThat(data.count("bid_deadline_reminder_deliveries")).isZero()
                } finally {
                    holder.rollback()
                }
            }
        } finally {
            executor.shutdown()
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun delivery_accountStatusCommitsAfterKeyShare_finalEligibilityExcludes() {
        data.rule(30)
        val notice = data.notice()
        data.accounts(1)
        data.follow(1, notice)
        val candidate = queries.next(null, 10000)!!
        val page = queries.recipients(candidate, null, 10000)
        val observed = ObservedDelivery()
        val executor = Executors.newSingleThreadExecutor()
        try {
            dataSource.connection.use { holder ->
                holder.autoCommit = false
                try {
                    val pid =
                        holder.createStatement().use { statement ->
                            statement.executeQuery("SELECT pg_backend_pid() FROM bid_notices WHERE id=$notice FOR UPDATE").use {
                                it.next()
                                it.getInt(1)
                            }
                        }
                    val future = executor.submit<BidDeadlineReminderBatchResult> { observed.service.deliver(candidate, page, 10000) }
                    awaitBlocking(observed.pid, pid)
                    assertThat(observed.events).containsExactly("account", "rule", "notice")
                    // KEY SHARE는 비키 상태 UPDATE를 막지 않는다. 최종 조회 이전에 커밋된 상태만 보장한다.
                    jdbc.update("UPDATE accounts SET status='SUSPENDED' WHERE id=1")
                    holder.commit()
                    val result = future.get(5, TimeUnit.SECONDS)
                    assertThat(result.inserted).isZero()
                    assertThat(result.excluded).isOne()
                    assertThat(result.continueCandidate).isTrue()
                    assertThat(data.count("account_notifications")).isZero()
                } finally {
                    holder.rollback()
                }
            }
        } finally {
            executor.shutdown()
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun delivery_twoOverlappingTransactions_databaseBackstopCommitsOneLinkedEvent() {
        data.rule(30)
        val notice = data.notice()
        data.accounts(1)
        data.follow(1, notice)
        val candidate = queries.next(null, 10000)!!
        val page = queries.recipients(candidate, null, 10000)
        val first = ObservedDelivery()
        val second = ObservedDelivery()
        val executor = Executors.newFixedThreadPool(2)
        try {
            dataSource.connection.use { holder ->
                holder.autoCommit = false
                try {
                    val pid =
                        holder.createStatement().use { statement ->
                            statement.executeQuery("SELECT pg_backend_pid() FROM bid_notices WHERE id=$notice FOR UPDATE").use {
                                it.next()
                                it.getInt(1)
                            }
                        }
                    val one = executor.submit<BidDeadlineReminderBatchResult> { first.service.deliver(candidate, page, 10000) }
                    awaitBlocking(first.pid, pid)
                    val two = executor.submit<BidDeadlineReminderBatchResult> { second.service.deliver(candidate, page, 10000) }
                    awaitBlocking(second.pid)
                    holder.commit()
                    val results = listOf(one.get(5, TimeUnit.SECONDS), two.get(5, TimeUnit.SECONDS))
                    assertThat(results.map { it.inserted }).containsExactlyInAnyOrder(1, 0)
                    assertThat(results.map { it.excluded }).containsOnly(0)
                    assertThat(results.map { it.continueCandidate }).containsOnly(true)
                    assertThat(data.count("account_notifications")).isOne()
                    assertThat(data.count("bid_deadline_reminder_deliveries")).isOne()
                    assertThat(
                        jdbc.queryForObject(
                            "SELECT count(*) FROM bid_deadline_reminder_deliveries d JOIN account_notifications n ON n.id=d.notification_id AND n.account_id=d.account_id AND n.resource_id=d.bid_notice_id",
                            Int::class.java,
                        ),
                    ).isOne()
                } finally {
                    holder.rollback()
                }
            }
        } finally {
            executor.shutdown()
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun delivery_existingOrphan_rollsBackOtherRecipientsWithoutRepairingHistory() {
        data.rule(30)
        val notice = data.notice()
        data.accounts(3)
        data.follow(1, notice)
        data.follow(2, notice)
        data.follow(3, notice)
        val candidate = queries.next(null, 10000)!!
        val page = queries.recipients(candidate, null, 10000)
        assertThat(delivery.deliver(candidate, page.filter { it.accountId == 1L }, 10000).inserted).isOne()
        val key = "BID_NOTICE_DEADLINE_REMINDER:$notice:${candidate.deadline.toInstant()}:30"
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,title_snapshot,body_snapshot,action_path_snapshot,created_at) VALUES (2,'BID_NOTICE_DEADLINE_REMINDER',?,?,'orphan title','orphan body',?,?)",
            notice,
            key,
            "/bid-notices/$notice",
            data.now,
        )
        val original = jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")
        val originalLedger = jdbc.queryForList("SELECT * FROM bid_deadline_reminder_deliveries")
        assertThat(original).hasSize(2)
        assertThat(originalLedger).hasSize(1)
        assertThatThrownBy { delivery.deliver(candidate, page, 10000) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("연결이 일치하지")
        assertThat(jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")).isEqualTo(original)
        assertThat(jdbc.queryForList("SELECT * FROM bid_deadline_reminder_deliveries")).isEqualTo(originalLedger)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_notifications WHERE account_id=3", Int::class.java)).isZero()
    }

    // 실제 SQL과 Clock만 관측한다. 잠금·자격·저장·트랜잭션은 production 객체 그대로 실행한다.
    private inner class ObservedDelivery {
        val events = CopyOnWriteArrayList<String>()
        val pid = AtomicInteger()
        private val listener =
            object : ExecuteListener {
                override fun executeStart(ctx: ExecuteContext) {
                    val query = ctx.query()?.sql ?: return
                    val stage =
                        when {
                            query.contains("FOR KEY SHARE") -> "account"
                            query.contains("FOR SHARE") -> "rule"
                            query.contains("FOR UPDATE OF n") -> "notice"
                            query.contains("account_bid_notice_alerts") && query.contains("FOR UPDATE") -> "alert"
                            else -> return
                        }
                    if (pid.get() == 0) {
                        ctx.connection()!!.createStatement().use { statement ->
                            statement.executeQuery("SELECT pg_backend_pid()").use {
                                it.next()
                                pid.set(it.getInt(1))
                            }
                        }
                    }
                    events.add(stage)
                }
            }
        private val sql =
            BidDeadlineReminderSqlExecutor(DSL.using(dsl.configuration().deriveAppending(DefaultExecuteListenerProvider(listener))))
        private val observedClock =
            object : Clock() {
                override fun getZone(): ZoneId = clock.zone

                override fun withZone(zone: ZoneId): Clock = Clock.fixed(clock.instant(), zone)

                override fun instant(): Instant {
                    events.add("clock")
                    return clock.instant()
                }
            }
        val service =
            BidDeadlineReminderDeliveryService(
                BidDeadlineReminderDeliveryPersistenceAdapter(sql, BidDeadlineReminderBulkWriter(sql)),
                transactions,
                observedClock,
            )
    }

    private fun awaitBlocking(
        waiter: AtomicInteger,
        holder: Int? = null,
    ) {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500)
        var observed = false
        while (!observed && System.nanoTime() < until) {
            if (waiter.get() != 0) {
                observed =
                    if (holder == null) {
                        jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean::class.java, waiter.get()) == true
                    } else {
                        jdbc.queryForObject("SELECT ? = ANY(pg_blocking_pids(?))", Boolean::class.java, holder, waiter.get()) == true
                    }
            }
            if (!observed) LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5))
        }
        assertThat(observed).describedAs("actual PostgreSQL blocker for worker pid=%s holder=%s", waiter.get(), holder).isTrue()
        println(
            "MAT176 actual lock observation: " +
                jdbc.queryForMap(
                    "SELECT pid,wait_event_type,wait_event,pg_blocking_pids(pid) AS blockers,query FROM pg_stat_activity WHERE pid=?",
                    waiter.get(),
                ),
        )
    }
}
