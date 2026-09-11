package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderRunResult
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.ProcessBidDeadlineRemindersUseCase
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderTransactions
import kr.co.mate.mate_api.global.config.properties.BidDeadlineReminderProperties
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.jooq.impl.DataSourceConnectionProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.postgresql.util.PSQLException
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy
import org.springframework.jdbc.support.JdbcTransactionManager
import org.springframework.test.context.ActiveProfiles
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport
import javax.sql.DataSource

@SpringBootTest(properties = ["mate.bid-deadline-reminder.scheduler-enabled=false"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, ReminderClockConfiguration::class)
class BidDeadlineReminderTimeoutIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dataSource: DataSource

    @Autowired private lateinit var clock: ReminderMutableClock

    @Autowired private lateinit var properties: BidDeadlineReminderProperties

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var worker: ProcessBidDeadlineRemindersUseCase
    private lateinit var data: ReminderTestData
    private val settings =
        "SELECT pg_backend_pid() AS pid,current_setting('statement_timeout') AS statement," +
            "current_setting('lock_timeout') AS lock"

    @BeforeEach
    fun reset() {
        data = ReminderTestData(jdbc)
        data.reset()
        clock.current.set(data.now.toInstant())
    }

    @Test
    fun transaction_defaultTenSecondTimeout_cancelsSqlAndRestoresSameConnection() {
        withRetainedConnection { retainedJdbc, transactions, sql ->
            val before = retainedJdbc.queryForMap(settings)
            var inside: Map<String, Any?>? = null
            // pg_sleep는 경합 증명이 아니라 PostgreSQL statement 취소의 유한 진단 부하다.
            val failure =
                runCatching {
                    transactions.execute(false, 20000) { budget ->
                        inside = sql.fetch(budget, settings).first().intoMap()
                        sql.fetch(budget, "SELECT pg_sleep(15)")
                    }
                }.exceptionOrNull()
            assertThat(failure).isNotNull()
            assertThat(generateSequence(failure) { it.cause }.filterIsInstance<PSQLException>().single().sqlState).isEqualTo("57014")
            assertThat(inside!!["pid"]).isEqualTo(before["pid"])
            assertThat(inside!!["lock"]).isEqualTo("2s")
            assertThat(inside!!["statement"]).isNotEqualTo(before["statement"])
            val after = retainedJdbc.queryForMap(settings)
            assertThat(after).isEqualTo(before)
            println("MAT176 timeout rollback settings: before=$before inside=$inside after=$after sqlState=57014")
        }
    }

    @Test
    fun lock_defaultTwoSecondTimeout_restoresConnectionAfterActualBlocking() {
        val notice = data.notice()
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
                    val future =
                        executor.submit {
                            withRetainedConnection { retainedJdbc, transactions, sql ->
                                val before = retainedJdbc.queryForMap(settings)
                                assertThat(before["pid"]).isNotEqualTo(pid)
                                var inside: Map<String, Any?>? = null
                                val failure =
                                    runCatching {
                                        transactions.execute(false, 10000) { budget ->
                                            inside = sql.fetch(budget, settings).first().intoMap()
                                            sql.fetch(budget, "SELECT id FROM bid_notices WHERE id=? FOR UPDATE", notice)
                                        }
                                    }.exceptionOrNull()
                                assertThat(failure).isNotNull()
                                assertThat(
                                    generateSequence(failure) { it.cause }.filterIsInstance<PSQLException>().single().sqlState,
                                ).isEqualTo("55P03")
                                assertThat(inside!!["pid"]).isEqualTo(before["pid"])
                                assertThat(inside!!["lock"]).isEqualTo("2s")
                                assertThat(inside!!["statement"]).isNotEqualTo(before["statement"])
                                val after = retainedJdbc.queryForMap(settings)
                                assertThat(after).isEqualTo(before)
                                println("MAT176 lock timeout rollback settings: before=$before inside=$inside after=$after sqlState=55P03")
                            }
                        }
                    awaitBlocked(pid)
                    future.get(5, TimeUnit.SECONDS)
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
    fun process_defaultTwentySecondBudget_stopsNewBatchesAndNextTickRecovers() {
        data.rule(30)
        data.accounts(1)
        (1..12).forEach { data.follow(1, data.notice(it)) }
        val executor = Executors.newSingleThreadExecutor()
        try {
            dataSource.connection.use { holder ->
                holder.autoCommit = false
                try {
                    holder.createStatement().use { it.executeQuery("SELECT id FROM bid_notices ORDER BY id FOR UPDATE").close() }
                    val pid =
                        holder.createStatement().use { statement ->
                            statement.executeQuery("SELECT pg_backend_pid()").use {
                                it.next()
                                it.getInt(1)
                            }
                        }
                    val started = System.nanoTime()
                    val future = executor.submit<BidDeadlineReminderRunResult> { worker.processDue() }
                    awaitBlocked(pid)
                    val result = future.get(30, TimeUnit.SECONDS)
                    val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                    // 12개 모두 각 2초를 기다리지 않고 실행 예산에서 끊긴다. 단일 ms 경계는 주장하지 않는다.
                    assertThat(result.checkedCandidates).isBetween(2, 11)
                    assertThat(result.failedBatches).isPositive()
                    assertThat(result.createdNotifications).isZero()
                    assertThat(data.count("account_notifications")).isZero()
                    assertThat(data.count("bid_deadline_reminder_deliveries")).isZero()
                    println("MAT176 actual blocking run budget: elapsedMillis=$elapsed result=$result")
                    holder.rollback()
                    val recovered = worker.processDue()
                    assertThat(recovered.checkedCandidates).isEqualTo(12)
                    assertThat(recovered.createdNotifications).isEqualTo(12)
                    assertThat(recovered.failedBatches).isZero()
                    assertThat(data.count("bid_deadline_reminder_deliveries")).isEqualTo(12)
                } finally {
                    holder.rollback()
                }
            }
        } finally {
            executor.shutdown()
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue()
        }
    }

    /**
     * 풀에서 빌린 물리 연결 하나로 트랜잭션 전·중·후를 관찰한다.
     * 실제 REQUIRES_NEW와 SQL executor는 동일 DataSource에 바인딩된 Spring 트랜잭션에 참여한다.
     * JDBC·jOOQ의 close는 억제하고, 트랜잭션 관리자가 rollback과 상태 복원을 마친 뒤에도 연결을 보유한다.
     * 연결의 최종 반환은 바깥 use가 소유하므로 구성·실행·검증 중 예외가 나도 풀에 반환한다.
     * @param action 이 스레드에서만 보유 연결을 사용하는 JDBC 조회와 실제 트랜잭션·SQL 실행 및 검증
     */
    private fun withRetainedConnection(action: (JdbcTemplate, BidDeadlineReminderTransactions, BidDeadlineReminderSqlExecutor) -> Unit) {
        dataSource.connection.use { connection ->
            val retainedDataSource = SingleConnectionDataSource(connection, true)
            val retainedJdbc = JdbcTemplate(retainedDataSource)
            val transactions = BidDeadlineReminderTransactions(JdbcTransactionManager(retainedDataSource), properties)
            val connectionProvider = DataSourceConnectionProvider(TransactionAwareDataSourceProxy(retainedDataSource))
            val retainedDsl = DSL.using(dsl.configuration().derive(connectionProvider))
            action(retainedJdbc, transactions, BidDeadlineReminderSqlExecutor(retainedDsl))
        }
    }

    private fun awaitBlocked(holder: Int) {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500)
        var blocked = false
        while (!blocked && System.nanoTime() < until) {
            blocked =
                jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))",
                    Boolean::class.java,
                    holder,
                ) ==
                true
            if (!blocked) LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5))
        }
        assertThat(blocked).isTrue()
        println(
            "MAT176 timeout blocking: " +
                jdbc.queryForList(
                    "SELECT pid,wait_event_type,wait_event,pg_blocking_pids(pid) AS blockers FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid))",
                    holder,
                ),
        )
    }
}
