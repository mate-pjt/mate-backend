package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource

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
