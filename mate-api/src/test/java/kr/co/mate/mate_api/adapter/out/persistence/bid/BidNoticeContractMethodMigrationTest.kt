package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.time.Clock
import java.time.OffsetDateTime

class BidNoticeContractMethodMigrationTest {
    @Test
    fun migrate_v130Details_preservesChecksumAndLegacyValuesAndAllowsOldWriter() {
        val server = SharedPostgresTestServers.migration.container
        SharedPostgresTestServers.migration.resetMigrationDatabase(129)
        val dataSource = DriverManagerDataSource(server.jdbcUrl, server.username, server.password)
        val jdbc = JdbcTemplate(dataSource)
        val config = Flyway.configure().dataSource(dataSource).locations("classpath:db/migration")
        assertThat(
            config
                .target("130")
                .load()
                .migrate()
                .migrationsExecuted,
        ).isEqualTo(1)
        jdbc.update(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, source_version_at,
                contract_method, contract_method_grade, contract_method_raw)
            VALUES ('LEGACY-130', '00', 'synthetic', 'CONSTRUCTION', 'NORMAL', '2026-10-27T00:00:00Z',
                'LIMITED', 5, '  제한경쟁(5등급)  ')
            """.trimIndent(),
        )
        val before = jdbc.queryForMap("SELECT * FROM bid_notices WHERE bid_ntce_no = 'LEGACY-130'")
        val checksum = jdbc.queryForObject("SELECT checksum FROM flyway_schema_history WHERE version = '130'", Int::class.java)
        val flyway = config.target("130.1").load()
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1)
        val after = jdbc.queryForMap("SELECT * FROM bid_notices WHERE bid_ntce_no = 'LEGACY-130'")
        assertThat(after.filterKeys { it in before.keys }).isEqualTo(before)
        assertThat(after.filterKeys { it !in before.keys }.values).containsOnlyNulls()
        assertThat(
            jdbc.queryForObject("SELECT checksum FROM flyway_schema_history WHERE version = '130'", Int::class.java),
        ).isEqualTo(checksum)
        assertThat(flyway.migrate().migrationsExecuted).isZero()
        dataSource.connection.use { connection ->
            val old = LegacyBidNoticeWriterFixture(DSL.using(connection, SQLDialect.POSTGRES), Clock.systemUTC())
            assertThat(
                old.update(
                    BidNoticeUpsertCommand(
                        "LEGACY-130",
                        "00",
                        OffsetDateTime.parse("2026-10-27T01:00:00Z"),
                        "old newer",
                        contractMethod = ContractMethod.GENERAL,
                    ),
                ),
            ).isEqualTo(1)
        }
        assertThat(jdbc.queryForMap("SELECT contract_method_grade, contract_method_raw FROM bid_notices WHERE bid_ntce_no = 'LEGACY-130'"))
            .isEqualTo(before.filterKeys { it == "contract_method_grade" || it == "contract_method_raw" })
    }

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
