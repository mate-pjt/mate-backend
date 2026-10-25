package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource

class BidNoticeContractMethodMigrationTest {
    @Test
    fun migrate_existingRows_preservesEveryOldColumnAndLeavesDetailsNull() {
        val server = SharedPostgresTestServers.migration.container
        SharedPostgresTestServers.migration.resetMigrationDatabase(129)
        val jdbc = JdbcTemplate(DriverManagerDataSource(server.jdbcUrl, server.username, server.password))
        listOf(null, "LIMITED", "GENERAL").forEachIndexed { index, method ->
            jdbc.update(
                """
                INSERT INTO bid_notices (
                    bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status,
                    contract_method, source_version_at, budget_amount
                ) VALUES (?, '00', 'synthetic migration', 'CONSTRUCTION', 'NORMAL', ?,
                          '2026-06-24T08:00:00+09:00', 777)
                """.trimIndent(),
                "MAT277-MIG-$index",
                method,
            )
        }
        val before = jdbc.queryForList("SELECT * FROM bid_notices ORDER BY id")
        val flyway =
            Flyway
                .configure()
                .dataSource(server.jdbcUrl, server.username, server.password)
                .locations("classpath:db/migration")
                .target("130")
                .load()

        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1)
        val after = jdbc.queryForList("SELECT * FROM bid_notices ORDER BY id")
        assertThat(after).hasSize(3)
        after.zip(before).forEach { (actual, original) ->
            assertThat(actual["contract_method_grade"]).isNull()
            assertThat(actual["contract_method_raw"]).isNull()
            assertThat(actual.filterKeys { it in original.keys }).isEqualTo(original)
        }
        assertThat(flyway.migrate().migrationsExecuted).isZero()
        assertThat(jdbc.queryForList("SELECT * FROM bid_notices ORDER BY id")).isEqualTo(after)
    }
}
