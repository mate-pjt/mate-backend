package kr.co.mate.mate_api.adapter.out.persistence.bid

import com.zaxxer.hikari.HikariDataSource
import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationSqlOrder
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS
import kr.co.mate.mate_api.global.config.runtime.RuntimeJdbcPreparedStatementPolicy
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.jooq.Field
import org.jooq.Query
import org.jooq.ResultQuery
import org.jooq.SQLDialect
import org.jooq.Table
import org.jooq.impl.DSL
import org.junit.jupiter.api.Test
import org.postgresql.PGConnection
import org.postgresql.jdbc.AutoSave
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DataSourceUtils
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.time.OffsetDateTime
import java.util.function.Supplier

class BidNoticePurchaseItemSpecificationMigrationTest {
    @Test
    fun migrate_existingSpecifications_preservesRowsAndWidensBothColumns() {
        val server = SharedPostgresTestServers.migration.container
        val configuration =
            Flyway
                .configure()
                .dataSource(server.jdbcUrl, server.username, server.password)
                .locations("classpath:db/migration")
        val previousVersion =
            configuration
                .load()
                .info()
                .all()
                .mapNotNull { it.version?.version?.toIntOrNull() }
                .filter { it < 132 }
                .max()
        SharedPostgresTestServers.migration.resetMigrationDatabase(previousVersion)
        val jdbc = JdbcTemplate(DriverManagerDataSource(server.jdbcUrl, server.username, server.password))
        seedParents(jdbc)
        val tables = listOf("bid_notice_purchase_item_staging_rows", "bid_notice_purchase_items")
        listOf(null, "", "기존 규격", "가".repeat(2000)).forEachIndexed { index, specification ->
            jdbc.update(
                """
                INSERT INTO bid_notice_purchase_item_staging_rows
                    (target_id, source_payload_id, source_item_index, bid_clsfc_no, product_sequence_no, specification)
                VALUES (1, 1, ?, 'A', ?, ?)
                """.trimIndent(),
                index,
                index + 1,
                specification,
            )
            jdbc.update(
                """
                INSERT INTO bid_notice_purchase_items
                    (bid_notice_id, bid_clsfc_no, product_sequence_no, specification, last_source_payload_id, last_target_id)
                VALUES (1, 'A', ?, ?, 1, 1)
                """.trimIndent(),
                index + 1,
                specification,
            )
        }
        val before = tables.associateWith { jdbc.queryForList("SELECT * FROM $it ORDER BY id") }
        tables.forEach { table ->
            assertThat(columnType(jdbc, table)).isEqualTo("character varying")
            assertThatThrownBy {
                jdbc.update("UPDATE $table SET specification=? WHERE product_sequence_no=4", "가".repeat(2001))
            }.isInstanceOf(DataIntegrityViolationException::class.java)
            assertThat(jdbc.queryForList("SELECT * FROM $table ORDER BY id")).isEqualTo(before.getValue(table))
        }
        val flyway = configuration.target("132").load()

        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1)

        tables.forEach { table ->
            assertThat(columnType(jdbc, table)).isEqualTo("text")
            assertThat(
                jdbc.queryForObject(
                    "SELECT is_nullable FROM information_schema.columns WHERE table_schema='public' AND table_name=? AND column_name='specification'",
                    String::class.java,
                    table,
                ),
            ).isEqualTo("YES")
            assertThat(jdbc.queryForList("SELECT * FROM $table ORDER BY id")).isEqualTo(before.getValue(table))
            val longValue = "규격 日本語 café 🔧".repeat(300)
            jdbc.update("UPDATE $table SET specification=? WHERE product_sequence_no=4", longValue)
            assertThat(
                jdbc.queryForObject("SELECT specification FROM $table WHERE product_sequence_no=4", String::class.java),
            ).isEqualTo(longValue)
        }
        val after = tables.associateWith { jdbc.queryForList("SELECT * FROM $it ORDER BY id") }
        assertThat(flyway.migrate().migrationsExecuted).isZero()
        tables.forEach { table ->
            assertThat(jdbc.queryForList("SELECT * FROM $table ORDER BY id")).isEqualTo(after.getValue(table))
        }
    }

    @Test
    fun migrate_warmPreparedPurchaseQueries_reproducesTransactionFailureAndRecovery() {
        verifyWarmPreparedQueries()
    }

    @Test
    fun migrate_productionDataSource_preservesWarmPreparedTransactions() {
        purchaseQueries().forEach { (label, query, readOnly) ->
            verifyProductionPolicy(label, query, readOnly, businessFailure = false)
        }
    }

    @Test
    fun migrate_productionDataSource_businessFailureRollsBackEarlierWrite() {
        purchaseQueries().forEach { (label, query, readOnly) ->
            verifyProductionPolicy(label, query, readOnly, businessFailure = true)
        }
    }

    @Test
    fun migrate_oldVarcharFields_preservesLongInsertAndUpdateValues() {
        val server = SharedPostgresTestServers.migration.container
        SharedPostgresTestServers.migration.resetMigrationDatabase(131)
        val jdbc = JdbcTemplate(DriverManagerDataSource(server.jdbcUrl, server.username, server.password))
        seedParents(jdbc)
        withPolicyDataSource { dataSource ->
            val transaction = TransactionTemplate(DataSourceTransactionManager(dataSource))
            val legacyQueries = mutableListOf<Query>()
            var pid = 0
            transaction.executeWithoutResult {
                withConnection(dataSource) { same ->
                    val dsl = DSL.using(same, SQLDialect.POSTGRES)
                    pid = backendPid(same)
                    assertThat(same.unwrap(PGConnection::class.java).autosave).isEqualTo(AutoSave.CONSERVATIVE)
                    assertThat(same.unwrap(PGConnection::class.java).prepareThreshold).isEqualTo(5)
                    val metadata = dsl.meta()
                    listOf("bid_notice_purchase_item_staging_rows", "bid_notice_purchase_items").forEach { name ->
                        assertThat(columnType(jdbc, name)).isEqualTo("character varying")
                        val table = metadata.getTables(name).single { it.schema?.name == "public" }
                        val specification = legacySpecification(table)
                        assertThat(specification.dataType.length()).isEqualTo(2000)
                        assertThat(specification.dataType.typeName).isIn("varchar", "character varying")
                        legacyQueries += legacyWriteQueries(table)
                    }
                    repeat(6) { round ->
                        legacyQueries.forEach { query ->
                            query.attach(dsl.configuration())
                            if (query.params.containsKey("sequence")) query.bind("sequence", round + 1)
                            if (query.params.containsKey("sourceIndex")) query.bind("sourceIndex", round)
                            assertThat(query.execute()).isEqualTo(1)
                        }
                    }
                    legacyQueries.forEach { assertPrepared(same, it) }
                }
            }
            migrateTo132()
            val values = listOf("가".repeat(2791), "규격 日本語 café 🔧\n".repeat(300))
            values.forEachIndexed { index, value ->
                // 같은 옛 Field/Query를 유지한다. 직접 bind 실행과 제품의 batch(queries) 실행을 각각 확인한다.
                val sequence = index + 7
                transaction.executeWithoutResult {
                    withConnection(dataSource) { same ->
                        assertThat(backendPid(same)).isEqualTo(pid)
                        val dsl = DSL.using(same, SQLDialect.POSTGRES)
                        legacyQueries.forEach { query ->
                            query.attach(dsl.configuration())
                            assertThat(requireNotNull(query.getParam("specification")).dataType.length()).isEqualTo(2000)
                            query.bind("specification", value)
                            if (query.params.containsKey("sequence")) query.bind("sequence", sequence)
                            if (query.params.containsKey("sourceIndex")) query.bind("sourceIndex", sequence - 1)
                            assertThat(query.execute()).isEqualTo(1)
                        }
                    }
                }
                assertLegacyWrites(jdbc, sequence, value)
                transaction.executeWithoutResult {
                    withConnection(dataSource) { same ->
                        assertThat(backendPid(same)).isEqualTo(pid)
                        legacyQueries.forEach { query ->
                            if (query.params.containsKey("sequence")) query.bind("sequence", sequence + 100)
                            if (query.params.containsKey("sourceIndex")) query.bind("sourceIndex", sequence + 99)
                        }
                        assertThat(DSL.using(same, SQLDialect.POSTGRES).batch(legacyQueries).execute())
                            .containsExactly(1, 1, 1, 1)
                    }
                }
                assertLegacyWrites(jdbc, sequence + 100, value)
            }
        }
    }

    // field(name, String.class)는 coerce 과정에서 길이를 버리므로 실제 metadata Field 자체를 유지한다.
    @Suppress("UNCHECKED_CAST")
    private fun legacySpecification(table: Table<*>): Field<String> {
        val field = requireNotNull(table.field("specification"))
        assertThat(field.dataType.type).isEqualTo(String::class.java)
        return field as Field<String>
    }

    // V131 메타데이터의 VARCHAR(2000) Field를 고정한다. 공통 선택 컬럼도 기존 writer와 같은 set 형태로 구성한다.
    // staging INSERT의 충돌 무시와 active UPDATE의 id/deleted_at 조건은 제품 경로다. staging UPDATE만 보충 경계 검증이다.
    private fun legacyWriteQueries(table: Table<*>): List<Query> {
        val dsl = DSL.using(SQLDialect.POSTGRES)
        val staging = table.name == "bid_notice_purchase_item_staging_rows"
        val specification = legacySpecification(table)
        val id = requireNotNull(table.field("id", Long::class.javaObjectType))
        val sequence = requireNotNull(table.field("product_sequence_no", Int::class.javaObjectType))
        val at = OffsetDateTime.parse("2026-10-27T00:00:00Z")
        val common =
            linkedMapOf<String, Any?>(
                "item_classification_no" to null,
                "item_classification_name" to null,
                "detailed_item_no" to null,
                "detailed_item_name" to null,
                "quantity" to null,
                "unit" to null,
                "unit_price" to null,
                "delivery_deadline" to null,
                "delivery_days" to null,
                "delivery_place" to null,
                "delivery_condition" to null,
            )
        val inserted =
            LinkedHashMap(common).apply {
                put("bid_clsfc_no", "A")
                put("created_at", at)
                if (staging) {
                    put("target_id", 1L)
                    put("source_payload_id", 1L)
                } else {
                    put("bid_notice_id", 1L)
                    put("last_source_payload_id", 1L)
                    put("last_target_id", 1L)
                    put("updated_at", at)
                }
            }
        val insert =
            dsl
                .insertInto(table)
                .set(inserted.mapKeys { (name, _) -> requireNotNull(table.field(name)) })
                .set(sequence, DSL.param("sequence", sequence.dataType))
                .set(specification, DSL.param("specification", specification.dataType))
        val insertQuery: Query =
            if (staging) {
                val sourceIndex = requireNotNull(table.field("source_item_index", Int::class.javaObjectType))
                insert.set(sourceIndex, DSL.param("sourceIndex", sourceIndex.dataType)).onDuplicateKeyIgnore()
            } else {
                insert
            }
        val updated =
            LinkedHashMap(common).apply {
                if (!staging) {
                    put("last_source_payload_id", 1L)
                    put("last_target_id", 1L)
                    put("updated_at", at)
                }
            }
        val condition =
            id.eq(1L).and(
                if (staging) DSL.noCondition() else requireNotNull(table.field("deleted_at")).isNull,
            )
        val update =
            dsl
                .update(table)
                .set(updated.mapKeys { (name, _) -> requireNotNull(table.field(name)) })
                .set(specification, DSL.param("specification", specification.dataType))
                .where(condition)
        return listOf(insertQuery, update).onEach { query ->
            query.bind("specification", "original")
            if (query.params.containsKey("sequence")) query.bind("sequence", 1)
            if (query.params.containsKey("sourceIndex")) query.bind("sourceIndex", 0)
        }
    }

    private fun assertLegacyWrites(
        jdbc: JdbcTemplate,
        sequence: Int,
        expected: String,
    ) {
        listOf("bid_notice_purchase_item_staging_rows", "bid_notice_purchase_items").forEach { table ->
            assertThat(
                jdbc.queryForList(
                    "SELECT specification FROM $table WHERE id=1 OR product_sequence_no=? ORDER BY id",
                    String::class.java,
                    sequence,
                ),
            ).containsExactly(expected, expected)
        }
    }

    private fun purchaseQueries(): List<Triple<String, ResultQuery<*>, Boolean>> {
        val dsl = DSL.using(SQLDialect.POSTGRES)
        val staging = BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS
        val items = BID_NOTICE_PURCHASE_ITEMS
        return listOf(
            Triple(
                "staging",
                dsl
                    .selectFrom(staging)
                    .where(staging.TARGET_ID.`in`(listOf(1L)))
                    .orderBy(
                        staging.TARGET_ID,
                        staging.BID_CLSFC_NO,
                        staging.PRODUCT_SEQUENCE_NO,
                        staging.SOURCE_PAYLOAD_ID,
                        staging.SOURCE_ITEM_INDEX,
                    ),
                false,
            ),
            Triple(
                "active-items",
                dsl
                    .selectFrom(items)
                    .where(items.BID_NOTICE_ID.`in`(listOf(1L)))
                    .and(items.DELETED_AT.isNull)
                    .orderBy(items.BID_NOTICE_ID, items.BID_CLSFC_NO, items.PRODUCT_SEQUENCE_NO, items.ID),
                false,
            ),
            Triple(
                "page-items",
                dsl
                    .selectFrom(items)
                    .where(items.BID_NOTICE_ID.eq(1L).and(items.DELETED_AT.isNull))
                    .orderBy(
                        BidNoticeClassificationSqlOrder.ascending(items.BID_CLSFC_NO) +
                            listOf(items.PRODUCT_SEQUENCE_NO.asc(), items.ID.asc()),
                    ).limit(10)
                    .offset(0),
                true,
            ),
        )
    }

    private fun verifyWarmPreparedQueries() {
        val server = SharedPostgresTestServers.migration.container
        purchaseQueries().forEach { (label, query, readOnly) ->
            SharedPostgresTestServers.migration.resetMigrationDatabase(131)
            val jdbc = JdbcTemplate(DriverManagerDataSource(server.jdbcUrl, server.username, server.password))
            seedParents(jdbc)
            jdbc.update(
                "INSERT INTO bid_notice_purchase_item_staging_rows (target_id, source_payload_id, source_item_index, bid_clsfc_no, product_sequence_no, specification) VALUES (1, 1, 0, 'A', 1, 'original')",
            )
            jdbc.update(
                "INSERT INTO bid_notice_purchase_items (bid_notice_id, bid_clsfc_no, product_sequence_no, specification, last_source_payload_id, last_target_id) VALUES (1, 'A', 1, 'original', 1, 1)",
            )
            DriverManager.getConnection(server.jdbcUrl, server.username, server.password).use { old ->
                DriverManager.getConnection(server.jdbcUrl, server.username, server.password).use { auto ->
                    assertThat(old.metaData.driverVersion).isEqualTo("42.7.10")
                    assertThat(old.metaData.databaseMajorVersion).isEqualTo(16)
                    val pg = old.unwrap(PGConnection::class.java)
                    assertThat(pg.prepareThreshold).isEqualTo(5)
                    assertThat(pg.autosave).isEqualTo(AutoSave.NEVER)
                    old.transactionIsolation =
                        if (readOnly) Connection.TRANSACTION_REPEATABLE_READ else Connection.TRANSACTION_READ_COMMITTED
                    old.isReadOnly = readOnly
                    old.autoCommit = false
                    repeat(6) {
                        assertThat(readSpecifications(old, query)).containsExactly("original")
                        assertThat(readSpecifications(auto, query)).containsExactly("original")
                    }
                    assertPrepared(old, query)
                    assertPrepared(auto, query)
                    val pid = backendPid(old)
                    old.commit()
                    assertThat(
                        Flyway
                            .configure()
                            .dataSource(server.jdbcUrl, server.username, server.password)
                            .locations("classpath:db/migration")
                            .target("132")
                            .load()
                            .migrate()
                            .migrationsExecuted,
                    ).isEqualTo(1)
                    assertThat(backendPid(old)).isEqualTo(pid)
                    val failure =
                        org.junit.jupiter.api
                            .assertThrows<SQLException> { readSpecifications(old, query) }
                    assertThat(failure.sqlState).isEqualTo("0A000")
                    assertThat(failure.message).contains("cached plan must not change result type")
                    val aborted =
                        org.junit.jupiter.api.assertThrows<SQLException> {
                            old.createStatement().use { it.executeQuery("SELECT 1").close() }
                        }
                    assertThat(aborted.sqlState).isEqualTo("25P02")
                    old.rollback()
                    assertThat(readSpecifications(old, query)).containsExactly("original")
                    println("MAT279 baseline $label first=${failure.sqlState} next=${aborted.sqlState} rollbackRecovery=PASS")
                    assertThat(backendPid(old)).isEqualTo(pid)
                    old.commit()
                    assertThat(readSpecifications(auto, query)).containsExactly("original")
                    DriverManager.getConnection(server.jdbcUrl, server.username, server.password).use { fresh ->
                        fresh.transactionIsolation = old.transactionIsolation
                        fresh.isReadOnly = readOnly
                        fresh.autoCommit = false
                        assertThat(readSpecifications(fresh, query)).containsExactly("original")
                        fresh.commit()
                    }
                    val longValue = "긴 규격 日本語 🔧".repeat(300)
                    listOf("bid_notice_purchase_item_staging_rows", "bid_notice_purchase_items").forEach { table ->
                        jdbc.update("UPDATE $table SET specification=?", longValue)
                    }
                    assertThat(readSpecifications(old, query)).containsExactly(longValue)
                    old.commit()
                    println(
                        "MAT279 autosave=NEVER $label readOnly=$readOnly isolation=${old.transactionIsolation} prepared=true sameConnection=true queryAndCommit=PASS fresh=PASS autocommit=PASS longValue=PASS",
                    )
                }
            }
        }
    }

    // 실제 V131→V132를 적용하고 pool 교체 없이 같은 물리 연결에서 복구되는지 확인한다.
    private fun verifyProductionPolicy(
        label: String,
        query: ResultQuery<*>,
        readOnly: Boolean,
        businessFailure: Boolean,
    ) {
        val server = SharedPostgresTestServers.migration.container
        SharedPostgresTestServers.migration.resetMigrationDatabase(131)
        val jdbc = JdbcTemplate(DriverManagerDataSource(server.jdbcUrl, server.username, server.password))
        seedParents(jdbc)
        jdbc.update(
            "INSERT INTO bid_notice_purchase_item_staging_rows (target_id, source_payload_id, source_item_index, bid_clsfc_no, product_sequence_no, specification) VALUES (1, 1, 0, 'A', 1, 'original')",
        )
        jdbc.update(
            "INSERT INTO bid_notice_purchase_items (bid_notice_id, bid_clsfc_no, product_sequence_no, specification, last_source_payload_id, last_target_id) VALUES (1, 'A', 1, 'original', 1, 1)",
        )
        jdbc.execute("CREATE TABLE mat279_business_audit (id integer PRIMARY KEY)")
        jdbc.update("INSERT INTO mat279_business_audit VALUES (1)")
        withPolicyDataSource { dataSource ->
            val isolation = if (readOnly) Connection.TRANSACTION_REPEATABLE_READ else Connection.TRANSACTION_READ_COMMITTED
            val transaction =
                TransactionTemplate(DataSourceTransactionManager(dataSource)).apply {
                    isolationLevel = isolation
                    isReadOnly = readOnly && !businessFailure
                }
            var pid = 0
            transaction.executeWithoutResult {
                withConnection(dataSource) { same ->
                    val pg = same.unwrap(PGConnection::class.java)
                    assertThat(pg.autosave).isEqualTo(AutoSave.CONSERVATIVE)
                    assertThat(pg.prepareThreshold).isEqualTo(5)
                    assertThat(same.autoCommit).isFalse()
                    assertThat(same.isReadOnly).isEqualTo(readOnly && !businessFailure)
                    assertThat(same.transactionIsolation).isEqualTo(isolation)
                    pid = backendPid(same)
                    repeat(6) { assertThat(readSpecifications(same, query)).containsExactly("original") }
                    assertPrepared(same, query)
                }
            }
            if (businessFailure) {
                assertThatThrownBy {
                    transaction.executeWithoutResult {
                        withConnection(dataSource) { same ->
                            assertThat(backendPid(same)).isEqualTo(pid)
                            same.createStatement().use { it.executeUpdate("INSERT INTO mat279_business_audit VALUES (2)") }
                            migrateTo132()
                            assertThat(readSpecifications(same, query)).containsExactly("original")
                            assertPrepared(same, query)
                            val duplicate =
                                org.junit.jupiter.api.assertThrows<SQLException> {
                                    same.createStatement().use { it.executeUpdate("INSERT INTO mat279_business_audit VALUES (1)") }
                                }
                            assertThat(duplicate.sqlState).isEqualTo("23505")
                            val aborted =
                                org.junit.jupiter.api.assertThrows<SQLException> {
                                    same.createStatement().use { it.executeQuery("SELECT 1").close() }
                                }
                            assertThat(aborted.sqlState).isEqualTo("25P02")
                            throw DataIntegrityViolationException("합성 업무 오류", duplicate)
                        }
                    }
                }.isInstanceOfSatisfying(DataIntegrityViolationException::class.java) {
                    assertThat((it.cause as SQLException).sqlState).isEqualTo("23505")
                }
                assertThat(jdbc.queryForObject("SELECT count(*) FROM mat279_business_audit WHERE id=2", Int::class.java)).isZero()
                assertThat(jdbc.queryForObject("SELECT count(*) FROM mat279_business_audit WHERE id=1", Int::class.java)).isEqualTo(1)
            } else {
                migrateTo132()
            }
            transaction.executeWithoutResult {
                withConnection(dataSource) { same ->
                    assertThat(backendPid(same)).isEqualTo(pid)
                    assertThat(same.unwrap(PGConnection::class.java).autosave).isEqualTo(AutoSave.CONSERVATIVE)
                    assertThat(same.isReadOnly).isEqualTo(readOnly && !businessFailure)
                    assertThat(same.transactionIsolation).isEqualTo(isolation)
                    assertThat(readSpecifications(same, query)).containsExactly("original")
                    same.createStatement().use { statement ->
                        statement.executeQuery("SELECT 1").use { rows ->
                            assertThat(rows.next()).isTrue()
                            assertThat(rows.getInt(1)).isEqualTo(1)
                        }
                    }
                    assertPrepared(same, query)
                }
            }
            val longValue = "긴 규격 日本語 café 🔧\n".repeat(300)
            val tables = listOf("bid_notice_purchase_item_staging_rows", "bid_notice_purchase_items")
            transaction.isReadOnly = false
            transaction.executeWithoutResult {
                withConnection(dataSource) { same ->
                    assertThat(backendPid(same)).isEqualTo(pid)
                    tables.forEach { table ->
                        same.prepareStatement("UPDATE $table SET specification=?").use { update ->
                            update.setString(1, longValue)
                            assertThat(update.executeUpdate()).isEqualTo(1)
                        }
                    }
                }
            }
            tables.forEach { table ->
                assertThat(jdbc.queryForObject("SELECT specification FROM $table", String::class.java)).isEqualTo(longValue)
            }
            transaction.isReadOnly = readOnly && !businessFailure
            transaction.executeWithoutResult {
                withConnection(dataSource) { same ->
                    assertThat(backendPid(same)).isEqualTo(pid)
                    assertThat(readSpecifications(same, query)).containsExactly(longValue)
                    assertPrepared(same, query)
                }
            }
            println(
                "MAT279 productionPolicy $label businessFailure=$businessFailure samePid=true queryAndCommit=PASS longValueBothTables=PASS",
            )
        }
    }

    private fun withPolicyDataSource(action: (HikariDataSource) -> Unit) {
        val server = SharedPostgresTestServers.migration.container
        AnnotationConfigApplicationContext().use { context ->
            context.register(RuntimeJdbcPreparedStatementPolicy::class.java)
            context.registerBean(
                "dataSource",
                HikariDataSource::class.java,
                Supplier {
                    HikariDataSource().apply {
                        jdbcUrl = server.jdbcUrl
                        username = server.username
                        password = server.password
                        minimumIdle = 1
                        maximumPoolSize = 1
                    }
                },
            )
            context.refresh()
            val dataSource = context.getBean(HikariDataSource::class.java)
            action(dataSource)
        }
    }

    private fun withConnection(
        dataSource: HikariDataSource,
        action: (Connection) -> Unit,
    ) {
        val connection = DataSourceUtils.getConnection(dataSource)
        try {
            action(connection)
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource)
        }
    }

    private fun migrateTo132() {
        val server = SharedPostgresTestServers.migration.container
        val flyway =
            Flyway
                .configure()
                .dataSource(server.jdbcUrl, server.username, server.password)
                .locations("classpath:db/migration")
                .target("132")
                .load()
        assertThat(
            flyway
                .info()
                .current()
                .version.version,
        ).isEqualTo("131")
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1)
        assertThat(
            flyway
                .info()
                .current()
                .version.version,
        ).isEqualTo("132")
    }

    private fun readSpecifications(
        connection: Connection,
        query: ResultQuery<*>,
    ): List<String> =
        connection.prepareStatement(query.sql).use { statement ->
            query.bindValues.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
            statement.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) add(rows.getString("specification"))
                }
            }
        }

    private fun assertPrepared(
        connection: Connection,
        query: Query,
    ) {
        var parameterIndex = 0
        val preparedSql = Regex("\\?").replace(query.sql) { "\$${++parameterIndex}" }
        connection.prepareStatement("SELECT count(*) FROM pg_prepared_statements WHERE NOT from_sql AND statement = ?").use { statement ->
            statement.setString(1, preparedSql)
            statement.executeQuery().use { rows ->
                assertThat(rows.next()).isTrue()
                assertThat(rows.getInt(1)).isPositive()
            }
        }
    }

    private fun backendPid(connection: Connection): Int =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT pg_backend_pid()").use { rows ->
                check(rows.next())
                rows.getInt(1)
            }
        }

    private fun columnType(
        jdbc: JdbcTemplate,
        table: String,
    ): String? =
        jdbc.queryForObject(
            "SELECT data_type FROM information_schema.columns WHERE table_schema='public' AND table_name=? AND column_name='specification'",
            String::class.java,
            table,
        )

    private fun seedParents(jdbc: JdbcTemplate) {
        jdbc.update(
            """
            INSERT INTO bid_notices (id, bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES (1, 'MAT279-MIG', '00', 'synthetic', 'GOODS', 'NORMAL')
            """.trimIndent(),
        )
        jdbc.update(
            """
            INSERT INTO nara_collection_runs (id, collection_run_key, collection_mode, window_start, window_end)
            VALUES (1, 'MAT279-MIG', 'MANUAL_REPAIR', '2026-10-26T00:00:00Z', '2026-10-26T00:00:00Z')
            """.trimIndent(),
        )
        jdbc.update(
            """
            INSERT INTO bid_notice_purchase_item_collection_targets
                (id, collection_run_id, bid_notice_id, business_type, direct_request_key)
            VALUES (1, 1, 1, 'GOODS', 'MAT279-MIG')
            """.trimIndent(),
        )
        jdbc.update(
            """
            INSERT INTO nara_source_payload_processing_jobs
                (id, payload_type, request_key, collection_run_id, collection_operation, business_type, query_type,
                 page_no, status, item_count, succeeded_item_count, processed_at)
            VALUES (1, 'PURCHASE_ITEM', 'MAT279-MIG', 1, 'PURCHASE_ITEM', 'GOODS', 'BID_NOTICE_NO',
                    1, 'PROCESSED', 4, 4, '2026-10-26T00:00:00Z')
            """.trimIndent(),
        )
        jdbc.update(
            """
            INSERT INTO bid_notice_purchase_item_source_payloads
                (id, processing_job_id, request_key, source, source_operation, collection_mode, request_params,
                 payload_json, fetched_at, collection_run_id, collection_operation, business_type, query_type,
                 page_no, collection_target_id, target_page_count, item_count)
            VALUES (1, 1, 'MAT279-MIG', 'NARA', 'getBidPblancListInfoThngPurchsObjPrdct', 'MANUAL_REPAIR',
                    '{}'::jsonb, '{}'::jsonb, '2026-10-26T00:00:00Z', 1, 'PURCHASE_ITEM', 'GOODS', 'BID_NOTICE_NO', 1, 1, 1, 4)
            """.trimIndent(),
        )
    }
}
