package kr.co.mate.mate_api.adapter.out.persistence.bid

import com.zaxxer.hikari.HikariDataSource
import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.global.config.runtime.RuntimeJdbcPreparedStatementPolicy
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Query
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.postgresql.PGConnection
import org.postgresql.jdbc.AutoSave
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DataSourceUtils
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate
import java.lang.reflect.UndeclaredThrowableException
import java.math.BigDecimal
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.time.OffsetDateTime
import java.util.function.Supplier

class BidNoticeLowerBoundRateMigrationTest {
    @Test
    fun migrate_existingV129Rows_preservesValuesAndHistory() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(129)
        val jdbc = jdbc()
        listOf(null, "0", "87.745", "99.999").forEachIndexed { index, raw ->
            insert(jdbc, "MAT278-MIG-$index", raw?.toBigDecimal())
        }
        assertThatThrownBy { insert(jdbc, "MAT278-OLD-LIMIT", BigDecimal("100")) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        val before = jdbc.queryForList("SELECT * FROM bid_notices ORDER BY id")
        val history = jdbc.queryForList("SELECT version, checksum FROM flyway_schema_history ORDER BY installed_rank")
        val flyway = flyway()

        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(3)

        val after = jdbc.queryForList("SELECT * FROM bid_notices ORDER BY id")
        assertThat(after).hasSize(before.size)
        after.zip(before).forEach { (actual, original) ->
            assertThat(actual.filterKeys { it in original.keys }).isEqualTo(original)
        }
        assertThat(
            jdbc.queryForList("SELECT version, checksum FROM flyway_schema_history WHERE version::numeric <= 129 ORDER BY installed_rank"),
        ).isEqualTo(history)
        assertStorageType(jdbc)
        insert(jdbc, "MAT278-NEW-LIMIT", BigDecimal("100.000"))
        assertThat(
            jdbc.queryForObject("SELECT lower_bound_rate FROM bid_notices WHERE bid_ntce_no = 'MAT278-NEW-LIMIT'", BigDecimal::class.java),
        ).isEqualByComparingTo("100")
        val migrated = jdbc.queryForList("SELECT * FROM bid_notices ORDER BY id")
        assertThat(flyway.migrate().migrationsExecuted).isZero()
        assertThat(jdbc.queryForList("SELECT * FROM bid_notices ORDER BY id")).isEqualTo(migrated)
    }

    @Test
    fun migrate_emptyDatabase_appliesCompleteHistoryAndStoresUpperBoundary() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(0)
        val flyway = flyway()
        assertThat(flyway.migrate().migrationsExecuted).isPositive()
        assertThat(
            flyway
                .info()
                .current()
                .version.version,
        ).isEqualTo("131")
        flyway.validate()
        val jdbc = jdbc()
        assertStorageType(jdbc)
        insert(jdbc, "MAT278-EMPTY", BigDecimal("100"))
        assertThat(
            jdbc.queryForObject("SELECT lower_bound_rate FROM bid_notices WHERE bid_ntce_no = 'MAT278-EMPTY'", BigDecimal::class.java),
        ).isEqualByComparingTo("100")
    }

    @ParameterizedTest
    @CsvSource("false, 2", "true, 2", "false, 4", "true, 4")
    fun migrate_neverBaseline_reproducesCachedPlanAndAbortedTransaction(
        detailProjection: Boolean,
        isolation: Int,
    ) {
        val query = prepareOldQuery(detailProjection)
        oldConnection().use { autocommit ->
            oldConnection().use { connection ->
                assertThat(connection.metaData.driverVersion).isEqualTo("42.7.10")
                assertThat(connection.metaData.databaseMajorVersion).isEqualTo(16)
                val driver = connection.unwrap(PGConnection::class.java)
                assertThat(driver.autosave).isEqualTo(AutoSave.NEVER)
                assertThat(driver.prepareThreshold).isEqualTo(5)
                connection.transactionIsolation = isolation
                connection.isReadOnly = true
                connection.autoCommit = false
                val pid = backendPid(connection)
                repeat(6) {
                    assertThat(readRate(connection, query)).isEqualByComparingTo("99.999")
                    connection.commit()
                    assertThat(readRate(autocommit, query)).isEqualByComparingTo("99.999")
                }
                assertServerPrepared(autocommit)
                assertServerPrepared(connection)
                connection.commit()
                assertThat(flyway().migrate().migrationsExecuted).isEqualTo(1)
                assertStorageType(jdbc())
                jdbc().update("UPDATE bid_notices SET lower_bound_rate = 100 WHERE bid_ntce_no = 'MAT278-CACHED'")
                assertThatThrownBy { readRate(connection, query) }
                    .isInstanceOfSatisfying(SQLException::class.java) {
                        assertThat(it.sqlState).isEqualTo("0A000")
                        assertThat(it.message).contains("cached plan must not change result type")
                    }
                assertThatThrownBy { backendPid(connection) }
                    .isInstanceOfSatisfying(SQLException::class.java) { assertThat(it.sqlState).isEqualTo("25P02") }
                assertThat(driver.backendPID).isEqualTo(pid)
                connection.rollback()
                assertThat(backendPid(connection)).isEqualTo(pid)
                assertThat(readRate(connection, query)).isEqualByComparingTo("100")
                connection.commit()
                assertThat(readRate(autocommit, query)).isEqualByComparingTo("100")
                oldConnection().use { fresh ->
                    fresh.isReadOnly = true
                    fresh.autoCommit = false
                    assertThat(readRate(fresh, query)).isEqualByComparingTo("100")
                    fresh.commit()
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource("false, 2", "true, 2", "false, 4", "true, 4")
    fun migrate_productionPolicy_preservesSpringReadOnlyTransaction(
        detailProjection: Boolean,
        isolation: Int,
    ) {
        val query = prepareOldQuery(detailProjection)
        policyContext().use { context ->
            val pool = context.getBean(HikariDataSource::class.java)
            val pid = warm(pool, query, isolation)
            assertThat(flyway().migrate().migrationsExecuted).isEqualTo(1)
            assertStorageType(jdbc())
            jdbc().update("UPDATE bid_notices SET lower_bound_rate = 100 WHERE bid_ntce_no = 'MAT278-CACHED'")
            repeat(2) {
                transaction(pool, isolation, readOnly = true).executeWithoutResult {
                    connection(pool) { same ->
                        assertThat(same.unwrap(PGConnection::class.java).backendPID).isEqualTo(pid)
                        assertThat(readRate(same, query)).isEqualByComparingTo("100")
                        assertPolicyTransaction(same, isolation, readOnly = true)
                        assertThat(backendPid(same)).isEqualTo(pid)
                    }
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [Connection.TRANSACTION_READ_COMMITTED, Connection.TRANSACTION_REPEATABLE_READ])
    fun migrate_productionPolicy_preservesBusinessErrorAndWholeRollback(isolation: Int) {
        val query = prepareOldQuery(detailProjection = true)
        // bid_notices의 DDL 잠금과 충돌하지 않는 별도 합성 업무 테이블에 선행 쓰기를 둔다.
        jdbc().execute("CREATE TABLE mat278_atomicity_probe (id INTEGER PRIMARY KEY)")
        policyContext().use { context ->
            val pool = context.getBean(HikariDataSource::class.java)
            val pid = warm(pool, query, isolation)
            assertThatThrownBy {
                transaction(pool, isolation, readOnly = false).executeWithoutResult {
                    connection(pool) { same ->
                        assertThat(same.unwrap(PGConnection::class.java).backendPID).isEqualTo(pid)
                        same.createStatement().use { it.executeUpdate("INSERT INTO mat278_atomicity_probe VALUES (1)") }
                        assertThat(flyway().migrate().migrationsExecuted).isEqualTo(1)
                        assertThat(readRate(same, query)).isEqualByComparingTo("99.999")
                        assertPolicyTransaction(same, isolation, readOnly = false)
                        assertThat(backendPid(same)).isEqualTo(pid)
                        same.createStatement().use { statement ->
                            statement.executeQuery("SELECT count(*) FROM mat278_atomicity_probe").use { rows ->
                                check(rows.next())
                                assertThat(rows.getInt(1)).isEqualTo(1)
                            }
                        }
                        val duplicate =
                            runCatching {
                                same.createStatement().use { it.executeUpdate("INSERT INTO mat278_atomicity_probe VALUES (1)") }
                            }.exceptionOrNull()
                        assertThat(duplicate).isInstanceOfSatisfying(SQLException::class.java) {
                            assertThat(it.sqlState).isEqualTo("23505")
                        }
                        assertThatThrownBy { backendPid(same) }
                            .isInstanceOfSatisfying(SQLException::class.java) { assertThat(it.sqlState).isEqualTo("25P02") }
                        throw requireNotNull(duplicate)
                    }
                }
            }.isInstanceOfSatisfying(UndeclaredThrowableException::class.java) { wrapper ->
                assertThat(wrapper.undeclaredThrowable)
                    .isInstanceOfSatisfying(SQLException::class.java) { assertThat(it.sqlState).isEqualTo("23505") }
            }
            assertThat(jdbc().queryForObject("SELECT count(*) FROM mat278_atomicity_probe", Int::class.java)).isZero()
            transaction(pool, isolation, readOnly = true).executeWithoutResult {
                connection(pool) { same ->
                    assertThat(backendPid(same)).isEqualTo(pid)
                    assertThat(readRate(same, query)).isEqualByComparingTo("99.999")
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource("true, 2", "false, 2", "true, 4", "false, 4")
    fun migrate_oldNumericField_preservesInsertAndUpdateValuesAfterCommit(
        insertOperation: Boolean,
        isolation: Int,
    ) {
        prepareOldQuery(detailProjection = false)
        val metadata =
            jdbc().queryForMap(
                """
                SELECT numeric_precision, numeric_scale FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'bid_notices' AND column_name = 'lower_bound_rate'
                """.trimIndent(),
            )
        val precision = (metadata.getValue("numeric_precision") as Number).toInt()
        val scale = (metadata.getValue("numeric_scale") as Number).toInt()
        assertThat(precision).isEqualTo(5)
        assertThat(scale).isEqualTo(3)
        // coerce는 SQL CAST를 추가하지 않는다. 옛 generated field의 이름/BigDecimal binding/타입을 고정한다.
        val oldRate = BID_NOTICES.LOWER_BOUND_RATE.coerce(SQLDataType.NUMERIC(precision, scale))
        policyContext().use { context ->
            val pool = context.getBean(HikariDataSource::class.java)
            var pid = 0
            transaction(pool, isolation, readOnly = false).executeWithoutResult {
                connection(pool) { same ->
                    pid = backendPid(same)
                    assertPolicyTransaction(same, isolation, readOnly = false)
                    assertThat(same.unwrap(PGConnection::class.java).prepareThreshold).isEqualTo(5)
                    val dsl = DSL.using(same, SQLDialect.POSTGRES)
                    repeat(6) { index ->
                        val key = if (insertOperation) "MAT278-WARM-$index" else "MAT278-CACHED"
                        val query = oldRateWrite(dsl, oldRate, insertOperation, key, BigDecimal("99.999"), index)
                        assertOldRateParameter(query)
                        assertThat(query.execute()).isEqualTo(1)
                    }
                    assertServerPrepared(same)
                }
            }
            assertThat(flyway().migrate().migrationsExecuted).isEqualTo(1)
            assertStorageType(jdbc())
            val preparedKey = if (insertOperation) "MAT278-PREP" else "MAT278-CACHED"
            val batchKey = if (insertOperation) "MAT278-BATCH" else "MAT278-CACHED"
            val controlKey = if (insertOperation) "MAT278-CONTROL" else "MAT278-UPD-CONTROL"
            if (!insertOperation) insert(jdbc(), controlKey, BigDecimal("42.123"))
            transaction(pool, isolation, readOnly = false).executeWithoutResult {
                connection(pool) { same ->
                    assertThat(backendPid(same)).isEqualTo(pid)
                    assertPolicyTransaction(same, isolation, readOnly = false)
                    val dsl = DSL.using(same, SQLDialect.POSTGRES)
                    val prepared = oldRateWrite(dsl, oldRate, insertOperation, preparedKey, BigDecimal("100.000"), 10)
                    assertOldRateParameter(prepared)
                    assertThat(prepared.execute()).isEqualTo(1)
                }
            }
            assertCommittedRate(preparedKey, "100.000")
            transaction(pool, isolation, readOnly = false).executeWithoutResult {
                connection(pool) { same ->
                    assertThat(backendPid(same)).isEqualTo(pid)
                    val dsl = DSL.using(same, SQLDialect.POSTGRES)
                    // production executeExactBatch와 같은 List<Query> overload를 별도로 검증한다.
                    val batch =
                        listOf(
                            oldRateWrite(dsl, oldRate, insertOperation, batchKey, BigDecimal("100"), 11),
                            oldRateWrite(dsl, oldRate, insertOperation, controlKey, BigDecimal("99.999"), 11),
                        )
                    batch.forEach(::assertOldRateParameter)
                    assertThat(dsl.batch(batch).execute()).containsExactly(1, 1)
                }
            }
            assertCommittedRate(batchKey, "100")
            assertCommittedRate(controlKey, "99.999")
            assertThat(oldRate.dataType.precision()).isEqualTo(5)
            assertThat(oldRate.dataType.scale()).isEqualTo(3)
        }
    }

    // adapter의 insertInto/set/onConflict-doNothing 및 update/set/identity/freshness 형태를 보존한다.
    // 하한율 타입/바인딩 검증에 필요한 필드만 사용하므로 전체 구버전 adapter 실행을 대신하지 않는다.
    private fun oldRateWrite(
        dsl: DSLContext,
        oldRate: Field<BigDecimal>,
        insertOperation: Boolean,
        key: String,
        rate: BigDecimal,
        versionOffset: Int,
    ): Query {
        val version = OffsetDateTime.parse("2026-07-01T09:00:00+09:00").plusSeconds(versionOffset.toLong())
        if (insertOperation) {
            return dsl
                .insertInto(BID_NOTICES)
                .set(BID_NOTICES.BID_NTCE_NO, key)
                .set(BID_NOTICES.BID_NTCE_ORD, "00")
                .set(BID_NOTICES.SOURCE_VERSION_AT, version)
                .set(BID_NOTICES.NOTICE_NAME, "synthetic old numeric writer")
                .set(BID_NOTICES.BID_TYPE, "CONSTRUCTION")
                .set(BID_NOTICES.STATUS, "NORMAL")
                .set(oldRate, rate)
                .onConflict(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
                .doNothing()
        }
        return dsl
            .update(BID_NOTICES)
            .set(BID_NOTICES.SOURCE_VERSION_AT, version)
            .set(oldRate, rate)
            .where(BID_NOTICES.BID_NTCE_NO.eq(key))
            .and(BID_NOTICES.BID_NTCE_ORD.eq("00"))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICES.BID_TYPE.eq("CONSTRUCTION"))
            .and(BID_NOTICES.SOURCE_VERSION_AT.isNull.or(BID_NOTICES.SOURCE_VERSION_AT.lt(version)))
    }

    private fun assertOldRateParameter(query: Query) {
        val rateParameter = query.params.values.single { it.value is BigDecimal }
        assertThat(rateParameter.dataType.precision()).isEqualTo(5)
        assertThat(rateParameter.dataType.scale()).isEqualTo(3)
    }

    private fun assertCommittedRate(
        key: String,
        expected: String,
    ) {
        assertThat(
            jdbc().queryForObject(
                "SELECT lower_bound_rate FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = '00'",
                BigDecimal::class.java,
                key,
            ),
        ).isEqualByComparingTo(expected)
    }

    private fun prepareOldQuery(detailProjection: Boolean): Query {
        SharedPostgresTestServers.migration.resetMigrationDatabase(129)
        val server = SharedPostgresTestServers.migration.container
        val before =
            Flyway
                .configure()
                .dataSource(server.jdbcUrl, server.username, server.password)
                .locations("classpath:db/migration")
                .target("130.1")
                .load()
        before.migrate()
        assertThat(
            before
                .info()
                .current()
                .version.version,
        ).isEqualTo("130.1")
        val jdbc = jdbc()
        val columns =
            jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns " +
                    "WHERE table_schema = 'public' AND table_name = 'bid_notices' ORDER BY ordinal_position",
                String::class.java,
            )
        assertThat(columns).contains("contract_method_grade", "contract_method_raw", "contract_method_detail_source_version_at")
        insert(jdbc, "MAT278-CACHED", BigDecimal("99.999"))
        val id = jdbc.queryForObject("SELECT id FROM bid_notices WHERE bid_ntce_no = 'MAT278-CACHED'", Long::class.java)!!
        return oldReadQuery(columns, id, detailProjection)
    }

    // 부모 production BeanPostProcessor가 Spring 초기화 과정에서 실제 Hikari에 정책을 적용한다.
    // driver.autosave 직접 변경이나 테스트 전용 autosave 옵션으로 성공 경로를 대체하지 않는다.
    private fun policyContext(): AnnotationConfigApplicationContext =
        AnnotationConfigApplicationContext().apply {
            register(RuntimeJdbcPreparedStatementPolicy::class.java)
            registerBean(
                "dataSource",
                HikariDataSource::class.java,
                Supplier<HikariDataSource> {
                    val server = SharedPostgresTestServers.migration.container
                    HikariDataSource().apply {
                        jdbcUrl = server.jdbcUrl
                        username = server.username
                        password = server.password
                        minimumIdle = 1
                        maximumPoolSize = 1
                    }
                },
            )
            refresh()
        }

    private fun transaction(
        pool: HikariDataSource,
        isolation: Int,
        readOnly: Boolean,
    ) = TransactionTemplate(DataSourceTransactionManager(pool)).apply {
        isolationLevel = isolation
        isReadOnly = readOnly
    }

    private fun connection(
        pool: HikariDataSource,
        action: (Connection) -> Unit,
    ) {
        val same = DataSourceUtils.getConnection(pool)
        try {
            action(same)
        } finally {
            DataSourceUtils.releaseConnection(same, pool)
        }
    }

    private fun warm(
        pool: HikariDataSource,
        query: Query,
        isolation: Int,
    ): Int {
        var pid = 0
        transaction(pool, isolation, readOnly = true).executeWithoutResult {
            connection(pool) { same ->
                pid = backendPid(same)
                assertThat(same.metaData.driverVersion).isEqualTo("42.7.10")
                assertThat(same.metaData.databaseMajorVersion).isEqualTo(16)
                assertThat(same.unwrap(PGConnection::class.java).prepareThreshold).isEqualTo(5)
                assertPolicyTransaction(same, isolation, readOnly = true)
                repeat(6) { assertThat(readRate(same, query)).isEqualByComparingTo("99.999") }
                assertServerPrepared(same)
            }
        }
        return pid
    }

    private fun assertPolicyTransaction(
        connection: Connection,
        isolation: Int,
        readOnly: Boolean,
    ) {
        assertThat(connection.unwrap(PGConnection::class.java).autosave).isEqualTo(AutoSave.CONSERVATIVE)
        connection.createStatement().use { statement ->
            statement.executeQuery("SHOW transaction_isolation").use { rows ->
                check(rows.next())
                assertThat(rows.getString(1)).isEqualTo(
                    if (isolation == Connection.TRANSACTION_READ_COMMITTED) "read committed" else "repeatable read",
                )
            }
            statement.executeQuery("SHOW transaction_read_only").use { rows ->
                check(rows.next())
                assertThat(rows.getString(1)).isEqualTo(if (readOnly) "on" else "off")
            }
        }
    }

    private fun oldReadQuery(
        oldColumns: List<String>,
        id: Long,
        detailProjection: Boolean,
    ): Query {
        val dsl = DSL.using(SQLDialect.POSTGRES)
        val fields = oldColumns.map { name -> requireNotNull(BID_NOTICES.field(name)) }
        if (!detailProjection) {
            // V130.1 MAT-277 BidNoticePersistenceAdapter.findByBidNtceNoAndBidNtceOrd의 selectFrom 전개와 문자열 bind.
            return dsl
                .select(fields)
                .from(BID_NOTICES)
                .where(BID_NOTICES.DELETED_AT.isNull)
                .and(BID_NOTICES.BID_NTCE_NO.eq("MAT278-CACHED"))
                .and(BID_NOTICES.BID_NTCE_ORD.eq("00"))
        }
        // V130.1 MAT-277 BidNoticeQueryPersistenceAdapter.findDetail/readFields의 projection, join, bind 순서.
        return dsl
            .select(
                fields +
                    listOf(
                        BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS,
                        BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT,
                        BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST,
                        BID_NOTICE_BASE_AMOUNTS.SOURCE_INPUT_AT,
                        BID_NOTICE_BASE_AMOUNTS.SOURCE_PAYLOAD_ID,
                        BID_NOTICE_A_VALUES.ACQUISITION_STATUS,
                    ),
            ).from(BID_NOTICES)
            .leftJoin(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
            .on(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .leftJoin(BID_NOTICE_BASE_AMOUNTS)
            .on(
                BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID
                    .eq(BID_NOTICES.ID)
                    .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq("NOTICE"))
                    .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull),
            ).leftJoin(BID_NOTICE_A_VALUES)
            .on(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .where(BID_NOTICES.ID.eq(id))
            .and(BID_NOTICES.DELETED_AT.isNull)
    }

    private fun oldConnection(): Connection {
        val server = SharedPostgresTestServers.migration.container
        return DriverManager.getConnection(server.jdbcUrl, server.username, server.password)
    }

    private fun backendPid(connection: Connection): Int =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT pg_backend_pid()").use { rows ->
                check(rows.next())
                rows.getInt(1)
            }
        }

    private fun assertServerPrepared(connection: Connection) {
        connection.createStatement().use { statement ->
            statement
                .executeQuery(
                    "SELECT count(*) FROM pg_prepared_statements " +
                        "WHERE NOT from_sql AND statement LIKE '%lower_bound_rate%' AND generic_plans + custom_plans > 0",
                ).use { rows ->
                    check(rows.next())
                    assertThat(rows.getInt(1)).isEqualTo(1)
                }
        }
    }

    private fun readRate(
        connection: Connection,
        query: Query,
    ): BigDecimal =
        connection.prepareStatement(query.sql).use { statement ->
            query.bindValues.forEachIndexed { index, value ->
                when (value) {
                    is String -> statement.setString(index + 1, value)
                    is Long -> statement.setLong(index + 1, value)
                    else -> error("Unexpected old query binding type")
                }
            }
            statement.executeQuery().use { rows ->
                check(rows.next())
                val rate = rows.getBigDecimal("lower_bound_rate")
                assertThat(rows.next()).isFalse()
                rate
            }
        }

    private fun assertStorageType(jdbc: JdbcTemplate) {
        val column =
            jdbc.queryForMap(
                """
                SELECT numeric_precision, numeric_scale, is_nullable
                FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'bid_notices' AND column_name = 'lower_bound_rate'
                """.trimIndent(),
            )
        assertThat(column["numeric_precision"]).isEqualTo(6)
        assertThat(column["numeric_scale"]).isEqualTo(3)
        assertThat(column["is_nullable"]).isEqualTo("YES")
    }

    private fun insert(
        jdbc: JdbcTemplate,
        key: String,
        rate: BigDecimal?,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notices (
                bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, lower_bound_rate,
                source_version_at, budget_amount
            ) VALUES (?, '00', 'synthetic lower bound rate', 'CONSTRUCTION', 'NORMAL', ?,
                      '2026-06-24T08:00:00+09:00', 777)
            """.trimIndent(),
            key,
            rate,
        )
    }

    private fun jdbc(): JdbcTemplate {
        val server = SharedPostgresTestServers.migration.container
        return JdbcTemplate(DriverManagerDataSource(server.jdbcUrl, server.username, server.password))
    }

    private fun flyway(): Flyway {
        val server = SharedPostgresTestServers.migration.container
        return Flyway
            .configure()
            .dataSource(server.jdbcUrl, server.username, server.password)
            .locations("classpath:db/migration")
            .target("131")
            .load()
    }
}
