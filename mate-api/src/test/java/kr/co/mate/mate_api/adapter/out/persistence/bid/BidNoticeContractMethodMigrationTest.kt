package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.time.Clock
import java.time.OffsetDateTime

class BidNoticeContractMethodMigrationTest {
    @Test
    fun `협상계약 제약은 교체 직후 새 값을 검사하고 다음 마이그레이션에서 기존 행까지 검증한다`() {
        val server = SharedPostgresTestServers.migration.container
        SharedPostgresTestServers.migration.resetMigrationDatabase(151)
        val dataSource = DriverManagerDataSource(server.jdbcUrl, server.username, server.password)
        val jdbc = JdbcTemplate(dataSource)
        val config = Flyway.configure().dataSource(dataSource).locations("classpath:db/migration")
        jdbc.update(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, contract_method, source_version_at)
            VALUES ('LEGACY-157', '00', '기존 공고', 'CONSTRUCTION', 'NORMAL', 'GENERAL', now())
            """.trimIndent(),
        )
        jdbc.update(
            """
            WITH member AS (INSERT INTO accounts(email, status) VALUES ('filter157@example.invalid', 'ACTIVE') RETURNING id)
            INSERT INTO account_bid_notice_filters(account_id, version, contract_methods)
            SELECT id, 1, ARRAY['LIMITED', 'PRIVATE'] FROM member
            """.trimIndent(),
        )

        fun contractRows() =
            jdbc.queryForMap(
                """
                SELECT b.contract_method, f.contract_methods::text AS methods, f.version
                FROM bid_notices b CROSS JOIN account_bid_notice_filters f
                JOIN accounts a ON a.id = f.account_id
                WHERE b.bid_ntce_no = 'LEGACY-157' AND a.email = 'filter157@example.invalid'
                """.trimIndent(),
            )

        fun validated() =
            jdbc.queryForList(
                """
                SELECT convalidated FROM pg_constraint
                WHERE (conrelid = 'bid_notices'::regclass AND conname = 'chk_bid_notices_contract_method_detail_snapshot')
                   OR (conrelid = 'account_bid_notice_filters'::regclass AND conname = 'chk_account_bid_notice_filters_contract_methods')
                """.trimIndent(),
                Boolean::class.java,
            )

        val before = contractRows()
        config.target("157").load().migrate()
        assertThat(validated()).containsExactly(false, false)
        assertThatThrownBy {
            jdbc.update("UPDATE bid_notices SET contract_method_detail_method = 'NEGOTIATED' WHERE bid_ntce_no = 'LEGACY-157'")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
            .hasMessageContaining("chk_bid_notices_contract_method_detail_snapshot")
        assertThatThrownBy {
            jdbc.update("UPDATE account_bid_notice_filters SET contract_methods = ARRAY['UNKNOWN']")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
            .hasMessageContaining("chk_account_bid_notice_filters_contract_methods")

        config.target("157.1").load().migrate()
        assertThat(validated()).containsExactly(true, true)
        assertThat(contractRows()).isEqualTo(before)
    }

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
