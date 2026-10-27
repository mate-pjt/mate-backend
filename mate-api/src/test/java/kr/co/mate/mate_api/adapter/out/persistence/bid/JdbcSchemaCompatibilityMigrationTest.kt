package kr.co.mate.mate_api.adapter.out.persistence.bid

import com.zaxxer.hikari.HikariDataSource
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.postgresql.PGConnection
import org.postgresql.jdbc.AutoSave
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.datasource.DataSourceUtils
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import javax.sql.DataSource
import kotlin.system.measureNanoTime

/**
 * V131/V132 파일을 실행하는 테스트가 아니다. 동일 ALTER를 synthetic table에 적용해 driver 계약을 분리한다.
 * TestcontainersConfiguration이 이미 최신 Flyway template을 복제한다. 단일 연결의 PID 검증에서는
 * 시작 시 두 연결을 빌리는 Flyway 재검증만 끄며 실제 migration 실행은 별도 MigrationTest가 담당한다.
 */
@SpringBootTest(
    properties = [
        "spring.datasource.hikari.minimum-idle=1",
        "spring.datasource.hikari.maximum-pool-size=1",
        "spring.flyway.enabled=false",
    ],
)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class JdbcSchemaCompatibilityMigrationTest {
    @Autowired private lateinit var dataSource: DataSource

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @ParameterizedTest
    @ValueSource(ints = [Connection.TRANSACTION_READ_COMMITTED, Connection.TRANSACTION_REPEATABLE_READ])
    fun actualSpringReadOnlyTransaction_recoversCachedPlanOnSamePhysicalConnection(isolation: Int) {
        listOf("numeric", "text").forEach { kind ->
            val table = table(kind)
            val sql = "SELECT id, value FROM $table WHERE id = ?"
            val pid = warm(sql, isolation)
            alter(table, kind)
            transaction(isolation, true).executeWithoutResult {
                connection { same ->
                    assertThat(same.unwrap(PGConnection::class.java).backendPID).isEqualTo(pid)
                    assertThat(same.unwrap(PGConnection::class.java).autosave).isEqualTo(AutoSave.CONSERVATIVE)
                    assertThat(same.isReadOnly).isTrue()
                    assertThat(same.transactionIsolation).isEqualTo(isolation)
                    assertThat(read(same, sql)).isEqualTo(if (kind == "numeric") "99.999" else "합성 규격")
                    assertThat(scalar(same, "SELECT 1")).isEqualTo(1)
                }
            }
            // 다음 transaction도 살아 있고 server prepare를 비활성화하지 않았다.
            assertThat(warm(sql, isolation)).isEqualTo(pid)
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [Connection.TRANSACTION_READ_COMMITTED, Connection.TRANSACTION_REPEATABLE_READ])
    fun businessFailure_afterDdlRecovery_propagatesAndRollsBackEarlierWrite(isolation: Int) {
        val target = table("text")
        val audit = table("text")
        val sql = "SELECT id, value FROM $target WHERE id = ?"
        val pid = warm(sql, isolation)
        assertThatThrownBy {
            transaction(isolation, false).executeWithoutResult {
                connection { same ->
                    assertThat(same.unwrap(PGConnection::class.java).backendPID).isEqualTo(pid)
                    same.createStatement().use { it.executeUpdate("INSERT INTO $audit VALUES (2, 'earlier write')") }
                    alter(target, "text")
                    assertThat(read(same, sql)).isEqualTo("합성 규격")
                    val duplicate =
                        runCatching {
                            same.createStatement().use { it.executeUpdate("INSERT INTO $audit VALUES (1, 'duplicate')") }
                        }.exceptionOrNull() as SQLException
                    assertThat(duplicate.sqlState).isEqualTo("23505")
                    assertThatThrownBy { scalar(same, "SELECT 1") }
                        .isInstanceOfSatisfying(SQLException::class.java) { assertThat(it.sqlState).isEqualTo("25P02") }
                    throw duplicate
                }
            }
        }.isInstanceOfSatisfying(java.lang.reflect.UndeclaredThrowableException::class.java) { wrapper ->
            assertThat(wrapper.undeclaredThrowable)
                .isInstanceOfSatisfying(SQLException::class.java) { assertThat(it.sqlState).isEqualTo("23505") }
        }
        dataSource.connection.use { same ->
            assertThat(same.unwrap(PGConnection::class.java).backendPID).isEqualTo(pid)
            assertThat(scalar(same, "SELECT count(*) FROM $audit WHERE id = 2")).isZero()
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [Connection.TRANSACTION_READ_COMMITTED, Connection.TRANSACTION_REPEATABLE_READ])
    fun neverBaseline_reproducesCachedPlanFailureAndAbortedTransaction(isolation: Int) {
        listOf("numeric", "text").forEach { kind ->
            val target = table(kind)
            val sql = "SELECT id, value FROM $target WHERE id = ?"
            external().connection.use { old ->
                assertThat(old.unwrap(PGConnection::class.java).autosave).isEqualTo(AutoSave.NEVER)
                old.transactionIsolation = isolation
                old.isReadOnly = true
                old.autoCommit = false
                repeat(6) { read(old, sql) }
                assertPrepared(old, sql)
                old.commit()
                val pid = old.unwrap(PGConnection::class.java).backendPID
                alter(target, kind)
                assertThatThrownBy { read(old, sql) }
                    .isInstanceOfSatisfying(SQLException::class.java) { assertThat(it.sqlState).isEqualTo("0A000") }
                assertThatThrownBy { scalar(old, "SELECT 1") }
                    .isInstanceOfSatisfying(SQLException::class.java) { assertThat(it.sqlState).isEqualTo("25P02") }
                assertThat(old.unwrap(PGConnection::class.java).backendPID).isEqualTo(pid)
                old.rollback()
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [Connection.TRANSACTION_READ_COMMITTED, Connection.TRANSACTION_REPEATABLE_READ])
    fun nullableAddition_keepsOldF3e8ExpandedProjectionCompatible(isolation: Int) {
        val target = "compat_notice_${UUID.randomUUID().toString().replace("-", "")}"
        val added =
            setOf(
                "contract_method_grade",
                "contract_method_raw",
                "contract_method_detail_source_version_at",
                "contract_method_detail_source_payload_id",
                "contract_method_detail_method",
            )
        // f3e8 selectFrom(BID_NOTICES)는 '*'가 아니라 V129 generated table 전체 field를 펼친다.
        // 이 branch의 V130/130.1 추가 5개만 제외해 같은 순서의 고정 projection을 만든다.
        val fields = BID_NOTICES.fields().map { it.name }.filterNot { it in added }
        external().connection.use { ddl ->
            ddl.createStatement().use { statement ->
                statement.execute("CREATE TABLE $target (LIKE bid_notices INCLUDING DEFAULTS)")
                added.forEach { statement.execute("ALTER TABLE $target DROP COLUMN $it") }
                statement.execute(
                    "INSERT INTO $target (id, bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status) VALUES (1, 'OLD', '00', 'synthetic', 'CONSTRUCTION', 'NORMAL')",
                )
            }
        }
        val sql = "SELECT ${fields.joinToString(", ")} FROM $target WHERE id = ?"
        external().connection.use { legacy ->
            legacy.transactionIsolation = isolation
            legacy.isReadOnly = true
            legacy.autoCommit = false
            assertThat(legacy.unwrap(PGConnection::class.java).autosave).isEqualTo(AutoSave.NEVER)
            val legacyPid = legacy.unwrap(PGConnection::class.java).backendPID
            repeat(6) { read(legacy, sql) }
            assertPrepared(legacy, sql)
            legacy.commit()
            val pid = warm(sql, isolation)
            external().connection.use { ddl ->
                ddl.createStatement().use { statement ->
                    statement.execute(
                        "ALTER TABLE $target ADD COLUMN contract_method_grade smallint, ADD COLUMN contract_method_raw text, ADD COLUMN contract_method_detail_source_version_at timestamptz, ADD COLUMN contract_method_detail_source_payload_id bigint, ADD COLUMN contract_method_detail_method varchar(30)",
                    )
                }
            }
            transaction(isolation, true).executeWithoutResult {
                connection { same ->
                    assertThat(same.unwrap(PGConnection::class.java).backendPID).isEqualTo(pid)
                    same.prepareStatement(sql).use { query ->
                        query.setInt(1, 1)
                        query.executeQuery().use { rows ->
                            assertThat(rows.next()).isTrue()
                            assertThat(rows.metaData.columnCount).isEqualTo(fields.size)
                            assertThat(rows.getString("bid_ntce_no")).isEqualTo("OLD")
                        }
                    }
                    assertThat(scalar(same, "SELECT 1")).isEqualTo(1)
                }
            }
            assertThat(legacy.unwrap(PGConnection::class.java).backendPID).isEqualTo(legacyPid)
            assertThat(read(legacy, sql)).isEqualTo("OLD")
            assertThat(scalar(legacy, "SELECT 1")).isEqualTo(1)
            legacy.commit()
        }
    }

    @Test
    fun localCost_repeatedReadsAndManyQueryTransactions_recordsBaselineAndPolicy() {
        val target = table("numeric")
        val sql = "SELECT id, value FROM $target WHERE id = ?"
        external().connection.use { baseline ->
            dataSource.connection.use { policy ->
                val modes = listOf("never" to baseline, "conservative" to policy)
                modes.forEach { (_, same) ->
                    repeat(1000) { read(same, sql) }
                    same.autoCommit = false
                    repeat(1000) { read(same, sql) }
                    same.commit()
                    same.autoCommit = true
                }
                repeat(3) { round ->
                    (if (round % 2 == 0) modes else modes.reversed()).forEach { (mode, same) ->
                        val auto = measureNanoTime { repeat(500) { read(same, sql) } } / 1_000_000.0
                        same.autoCommit = false
                        val transactional =
                            measureNanoTime {
                                repeat(10) {
                                    repeat(100) { read(same, sql) }
                                    same.commit()
                                }
                            } / 1_000_000.0
                        val longTransaction =
                            measureNanoTime {
                                repeat(1000) { read(same, sql) }
                                same.commit()
                            } / 1_000_000.0
                        same.autoCommit = true
                        assertPrepared(same, sql)
                        println(
                            "SYNTHETIC_JDBC_COST round=$round mode=$mode driver=${same.metaData.driverVersion} " +
                                "autocommit500Ms=$auto tx10x100Ms=$transactional tx1x1000Ms=$longTransaction",
                        )
                    }
                }
            }
        }
    }

    private fun transaction(
        isolation: Int,
        readOnly: Boolean,
    ) = TransactionTemplate(transactionManager).apply {
        isolationLevel = isolation
        isReadOnly = readOnly
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    private fun connection(action: (Connection) -> Unit) {
        val connection = DataSourceUtils.getConnection(dataSource)
        try {
            action(connection)
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource)
        }
    }

    private fun warm(
        sql: String,
        isolation: Int,
    ): Int {
        var pid = 0
        transaction(isolation, true).executeWithoutResult {
            connection { same ->
                pid = same.unwrap(PGConnection::class.java).backendPID
                assertThat(same.unwrap(PGConnection::class.java).prepareThreshold).isEqualTo(5)
                repeat(6) { read(same, sql) }
                assertPrepared(same, sql)
            }
        }
        return pid
    }

    private fun assertPrepared(
        connection: Connection,
        sql: String,
    ) {
        connection.prepareStatement("SELECT count(*) FROM pg_prepared_statements WHERE statement = ?").use { query ->
            query.setString(1, sql.replace("?", "$1"))
            query.executeQuery().use { rows ->
                rows.next()
                assertThat(rows.getInt(1)).isPositive()
            }
        }
    }

    private fun read(
        connection: Connection,
        sql: String,
    ): String =
        connection.prepareStatement(sql).use { query ->
            query.setInt(1, 1)
            query.executeQuery().use { rows ->
                check(rows.next())
                rows.getString(2)
            }
        }

    private fun scalar(
        connection: Connection,
        sql: String,
    ): Int =
        connection.createStatement().use { query ->
            query.executeQuery(sql).use { rows ->
                rows.next()
                rows.getInt(1)
            }
        }

    private fun external(): DriverManagerDataSource {
        val pool = dataSource as HikariDataSource
        return DriverManagerDataSource(pool.jdbcUrl, pool.username, pool.password)
    }

    private fun table(kind: String): String {
        val name = "compat_${UUID.randomUUID().toString().replace("-", "")}"
        external().connection.use { ddl ->
            ddl.createStatement().use { statement ->
                statement.execute(
                    "CREATE TABLE $name (id integer PRIMARY KEY, value ${if (kind == "numeric") "numeric(5,3)" else "varchar(2000)"})",
                )
                statement.execute("INSERT INTO $name VALUES (1, ${if (kind == "numeric") "99.999" else "'합성 규격'"})")
            }
        }
        return name
    }

    private fun alter(
        table: String,
        kind: String,
    ) {
        external().connection.use { ddl ->
            ddl.createStatement().use {
                it.execute(
                    "ALTER TABLE $table ALTER COLUMN value TYPE ${if (kind == "numeric") "numeric(6,3)" else "text"}",
                )
            }
        }
    }
}
