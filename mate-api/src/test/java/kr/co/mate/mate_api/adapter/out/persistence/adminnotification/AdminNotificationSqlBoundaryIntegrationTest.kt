package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.service.adminnotification.AdminNotificationTransactions
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.jooq.autoconfigure.ExceptionTranslatorExecuteListener
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("local", "test")
@Import(TestcontainersConfiguration::class, AdminNotificationTestClockConfiguration::class)
class AdminNotificationSqlBoundaryIntegrationTest {
    @Autowired private lateinit var sql: AdminNotificationSqlExecutor

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var manager: PlatformTransactionManager

    @Autowired private lateinit var transactions: AdminNotificationTransactions

    @Autowired private lateinit var dispatches:
        kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean private lateinit var snapshots:
        kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecipientSnapshotPort

    @Test
    fun fetch_realStatementTimeout_failsWithinBoundAndWithoutCause() {
        val start = System.nanoTime()
        assertThatThrownBy {
            TransactionTemplate(manager).executeWithoutResult {
                sql.fetch(AdminNotificationDbBudget(150, 100), "SELECT pg_sleep(3)")
            }
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.cause).isNull()
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(2500)
    }

    @Test
    fun fetch_noTransactionAndSpentBudget_areNotEmptySuccess() {
        assertThatThrownBy { sql.fetch(AdminNotificationDbBudget(1000, 100), "SELECT 1") }.isInstanceOf(IllegalStateException::class.java)
        val budget = AdminNotificationDbBudget(1, 1)
        waitForElapsedMillis(5)
        assertThatThrownBy {
            TransactionTemplate(manager).executeWithoutResult { sql.fetch(budget, "SELECT 1") }
        }.isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun transactions_requiresNewUsesAnotherPidAndRealReadOnlyIsolation() {
        TransactionTemplate(manager).executeWithoutResult {
            val outerPid = jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!
            transactions.execute(true) { budget ->
                val row =
                    sql
                        .fetch(
                            budget,
                            "SELECT pg_backend_pid() AS pid, current_setting('transaction_read_only') AS ro, current_setting('transaction_isolation') AS isolation, current_setting('lock_timeout') AS lock_budget, extract(epoch FROM current_setting('statement_timeout')::interval)*1000 AS statement_budget",
                        ).single()
                assertThat(row.get("pid", Int::class.java)).isNotEqualTo(outerPid)
                assertThat(row.get("ro", String::class.java)).isEqualTo("on")
                assertThat(row.get("isolation", String::class.java)).isEqualTo("read committed")
                assertThat(row.get("lock_budget", String::class.java)).isEqualTo("2s")
                assertThat(transactions.timeoutSeconds).isEqualTo(10)
                assertThat(row.get("statement_budget", Long::class.java)).isBetween(1L, 10000L)
                1
            }
            assertThat(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)).isEqualTo(outerPid)
        }
    }

    @Test
    fun fetch_budgetSpentAfterActualSql_cannotStartAnotherStatement() {
        TransactionTemplate(manager).executeWithoutResult {
            val budget = AdminNotificationDbBudget(500, 100)
            assertThat(sql.fetch(budget, "SELECT pg_sleep(0.01),1 AS value").single().get("value", Int::class.java)).isEqualTo(1)
            waitForElapsedMillis(600)
            assertThatThrownBy { sql.fetch(budget, "SELECT 2") }.isInstanceOf(IllegalStateException::class.java)
        }
    }

    private fun waitForElapsedMillis(millis: Long) {
        val started = System.nanoTime()
        val duration = TimeUnit.MILLISECONDS.toNanos(millis)
        while (System.nanoTime() - started < duration) {
            java.util.concurrent.locks.LockSupport
                .parkNanos(duration - (System.nanoTime() - started))
        }
        assertThat(System.nanoTime() - started).isGreaterThanOrEqualTo(duration)
    }

    @Test
    fun fetch_realRowLockTimeout_isFiniteAndNotEmptySuccess() {
        val data = AdminNotificationTestFixture(jdbc)
        data.reset()
        data.account(1)
        jdbc.dataSource!!.connection.use { holder ->
            holder.autoCommit = false
            try {
                holder.createStatement().use {
                    it.execute("SET LOCAL lock_timeout='1s'")
                    it.execute("SET LOCAL statement_timeout='2s'")
                    it.executeQuery("SELECT id FROM accounts WHERE id=1 FOR UPDATE").close()
                }
                val started = System.nanoTime()
                assertThatThrownBy {
                    TransactionTemplate(manager).executeWithoutResult {
                        sql.fetch(AdminNotificationDbBudget(1000, 100), "SELECT id FROM accounts WHERE id=1 FOR UPDATE")
                    }
                }.isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.cause).isNull()
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                }
                assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(2500)
            } finally {
                holder.rollback()
            }
        }
    }

    @Test
    fun confirm_snapshotLockTimeout_rollsBackKeyAndAllowsOriginalRetry() {
        val data = AdminNotificationTestFixture(jdbc)
        data.reset()
        data.account(1)
        val command = data.command()
        var copyEntered = false
        org.mockito.Mockito
            .doAnswer { invocation ->
                copyEntered = true
                AdminNotificationRecipientSnapshotAdapter(sql).copy(invocation.getArgument(0), AdminNotificationDbBudget(200, 100))
            }.`when`(snapshots)
            .copy(
                org.mockito.ArgumentMatchers.any(
                    kr.co.mate.mate_api.application.port.out.adminnotification.CopyAdminNotificationRecipientsCommand::class.java,
                )
                    ?: kr.co.mate.mate_api.application.port.out.adminnotification.CopyAdminNotificationRecipientsCommand(
                        1,
                        command.target,
                        data.now,
                    ),
                org.mockito.ArgumentMatchers.any(AdminNotificationDbBudget::class.java) ?: AdminNotificationDbBudget(1000, 100),
            )
        jdbc.dataSource!!.connection.use { holder ->
            holder.autoCommit = false
            try {
                holder.createStatement().use {
                    it.execute("SET LOCAL lock_timeout='1s'")
                    it.execute("SET LOCAL statement_timeout='2s'")
                    it.executeQuery("SELECT id FROM accounts WHERE id=1 FOR UPDATE").close()
                }
                val started = System.nanoTime()
                assertThatThrownBy { dispatches.confirm(command) }.isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.cause).isNull()
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                }
                assertThat(copyEntered).isTrue()
                assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(2500)
                assertThat(data.count("admin_notification_dispatches")).isZero()
                assertThat(data.count("admin_notification_recipients")).isZero()
            } finally {
                holder.rollback()
            }
        }
        org.mockito.Mockito.reset(snapshots)
        assertThat(dispatches.confirm(command).newAcceptance).isTrue()
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = [true, false])
    fun localTimeouts_samePhysicalConnectionRestoreAfterCompletion(rollback: Boolean) {
        var before: List<String>? = null
        var after: List<String>? = null
        var completed = -1
        TransactionTemplate(manager).executeWithoutResult { status ->
            val connection =
                org.springframework.jdbc.datasource.DataSourceUtils
                    .getConnection(jdbc.dataSource!!)

            fun observe(): List<String> =
                connection.createStatement().use { statement ->
                    statement
                        .executeQuery(
                            "SELECT pg_backend_pid()::text,current_setting('statement_timeout'),current_setting('lock_timeout')",
                        ).use { row ->
                            check(row.next())
                            (1..3).map { row.getString(it) }
                        }
                }
            before = observe()
            sql.fetch(AdminNotificationDbBudget(1000, 100), "SELECT 1")
            assertThat(observe().drop(1)).isNotEqualTo(before!!.drop(1))
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                object : org.springframework.transaction.support.TransactionSynchronization {
                    override fun afterCompletion(completionStatus: Int) {
                        completed = completionStatus
                        // 거래 manager가 commit/rollback한 뒤, pool 반환 전 같은 물리 연결을 읽는다.
                        after = observe()
                    }
                },
            )
            org.springframework.jdbc.datasource.DataSourceUtils
                .releaseConnection(connection, jdbc.dataSource!!)
            if (rollback) status.setRollbackOnly()
        }
        assertThat(completed).isEqualTo(if (rollback) 1 else 0)
        assertThat(after).isEqualTo(before)
    }

    @Test
    fun diagnosticDebug_privateDslHidesRowsAndBootChainedPrelogIsExcluded() {
        val logger = org.slf4j.LoggerFactory.getLogger("org.jooq.tools.LoggerListener") as ch.qos.logback.classic.Logger
        val root = org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as ch.qos.logback.classic.Logger
        val original = logger.level
        val capture =
            ch.qos.logback.core.read
                .ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>()
        capture.start()
        root.addAppender(capture)
        val sentinel = "mat181-synthetic-private-sql-g9"

        fun leaked() =
            capture.list.any { event ->
                event.formattedMessage.contains(sentinel) ||
                    (event.throwableProxy?.let(ch.qos.logback.classic.spi.ThrowableProxyUtil::asString)?.contains(sentinel) == true)
            }
        try {
            // 의도적 DEBUG 진단이며 실제 local 기본값의 안전성 주장이 아니다. 원래 level은 finally에서 복구한다.
            logger.level = ch.qos.logback.classic.Level.DEBUG
            dsl.fetch("SELECT ?::text", sentinel)
            assertThat(leaked()).isTrue()
            capture.list.clear()
            TransactionTemplate(manager).executeWithoutResult {
                assertThat(
                    sql
                        .fetch(
                            AdminNotificationDbBudget(1000, 100),
                            "SELECT ?::text AS value",
                            sentinel,
                        ).single()
                        .get("value", String::class.java) ==
                        sentinel,
                ).isTrue()
            }
            assertThat(leaked()).isFalse()
            assertThat(dsl.configuration().executeListenerProviders().any { it.provide() is ExceptionTranslatorExecuteListener }).isTrue()
            var observedSqlState: String? = null
            val injector =
                object : ExecuteListener {
                    override fun exception(ctx: ExecuteContext) {
                        val actual = ctx.sqlException() ?: return
                        observedSqlState = actual.sqlState
                        val leading = SQLException(sentinel, "22012")
                        leading.setNextException(actual)
                        ctx.sqlException(leading)
                    }
                }
            val controlled =
                DSL.using(
                    dsl.configuration().derive(
                        DefaultExecuteListenerProvider(injector),
                        DefaultExecuteListenerProvider(ExceptionTranslatorExecuteListener.DEFAULT),
                    ),
                )
            capture.list.clear()
            // 실제 PostgreSQL 오류+설치된 Boot DEFAULT translator가 만드는 Spring 예외와 선행 ERROR를 positive control로 확인한다.
            assertThatThrownBy { controlled.fetch("SELECT 1/0") }.isInstanceOf(org.springframework.dao.DataAccessException::class.java)
            assertThat(observedSqlState).isEqualTo("22012")
            assertThat(
                capture.list.any {
                    it.loggerName == ExceptionTranslatorExecuteListener::class.java.name &&
                        it.level == ch.qos.logback.classic.Level.ERROR
                },
            ).isTrue()
            assertThat(leaked()).isTrue()
            capture.list.clear()
            observedSqlState = null
            val isolated = AdminNotificationSqlExecutor(controlled)
            assertThatThrownBy {
                TransactionTemplate(manager).executeWithoutResult { isolated.fetch(AdminNotificationDbBudget(1000, 100), "SELECT 1/0") }
            }.isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.cause).isNull()
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
            assertThat(observedSqlState).isEqualTo("22012")
            assertThat(capture.list.any { it.loggerName == ExceptionTranslatorExecuteListener::class.java.name }).isFalse()
            assertThat(leaked()).isFalse()
        } finally {
            logger.level = original
            root.detachAppender(capture)
            capture.stop()
        }
    }
}
