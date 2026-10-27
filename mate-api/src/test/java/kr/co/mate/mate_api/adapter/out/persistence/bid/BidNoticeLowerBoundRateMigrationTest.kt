package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.math.BigDecimal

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

        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2)

        val after = jdbc.queryForList("SELECT * FROM bid_notices ORDER BY id")
        assertThat(after).hasSize(before.size)
        after.zip(before).forEach { (actual, original) ->
            assertThat(actual.filterKeys { it in original.keys }).isEqualTo(original)
        }
        assertThat(
            jdbc.queryForList("SELECT version, checksum FROM flyway_schema_history WHERE version::int <= 129 ORDER BY installed_rank"),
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
