package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers
class RestrictionObservationWatermarkMigrationTest {
    @Test
    fun `V119 preserves legacy rows and constrains nullable success and typed diagnostic keys`() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(118)
        val postgres = server.container
        val jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        val notice =
            jdbc.queryForObject(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) VALUES ('OBS-MIG','00','test','CONSTRUCTION','NORMAL') RETURNING id",
                Long::class.java,
            )!!
        val run =
            jdbc.queryForObject(
                "INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end) VALUES ('observation','INCREMENTAL',now(),now()) RETURNING id",
                Long::class.java,
            )!!
        jdbc.update(
            "INSERT INTO nara_collection_run_operations(collection_run_id,operation,status,total_count) VALUES (?,'LICENSE_LIMIT','COMPLETED',1)",
            run,
        )
        val tables =
            listOf(
                "bid_notice_license_limit_publications",
                "bid_notice_participation_region_publications",
                "bid_notice_enrichment_statuses",
                "nara_collection_run_operations",
            )
        tables.take(2).forEach {
            jdbc.update("INSERT INTO $it(bid_notice_id,outcome,collection_run_id,published_at) VALUES (?,'NO_ROWS',?,now())", notice, run)
        }
        jdbc.update(
            "INSERT INTO bid_notice_enrichment_statuses(bid_notice_id,enrichment_type,status,collection_run_id,processed_at) VALUES (?,'LICENSE_LIMIT','NO_ROWS',?,now())",
            notice,
            run,
        )
        val columns =
            tables.associateWith { table ->
                jdbc.queryForList(
                    "SELECT column_name FROM information_schema.columns WHERE table_schema='public' AND table_name=? ORDER BY ordinal_position",
                    String::class.java,
                    table,
                )
            }
        val before = tables.associateWith { jdbc.queryForList("SELECT ${columns.getValue(it).joinToString(",")} FROM $it ORDER BY 1") }
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("119"))
            .load()
            .migrate()
        assertThat(
            tables.associateWith {
                jdbc.queryForList("SELECT ${columns.getValue(it).joinToString(",")} FROM $it ORDER BY 1")
            },
        ).isEqualTo(before)
        tables.take(2).forEach { table ->
            assertThat(jdbc.queryForMap("SELECT observed_at,observation_source_payload_id FROM $table").values).containsOnlyNulls()
            assertThatThrownBy {
                jdbc.update(
                    "UPDATE $table SET observed_at=now()",
                )
            }.isInstanceOf(DataIntegrityViolationException::class.java)
            assertThatThrownBy {
                jdbc.update("UPDATE $table SET observation_source_payload_id=-1")
            }.isInstanceOf(DataIntegrityViolationException::class.java)
            assertThatThrownBy { jdbc.update("UPDATE $table SET observed_at=now(),observation_source_payload_id=-1") }
                .isInstanceOf(DataIntegrityViolationException::class.java)
        }
        listOf(
            "diagnostic_observed_at=now()",
            "diagnostic_observed_at=now(),diagnostic_kind='FETCHED'",
            "diagnostic_observed_at=now(),diagnostic_kind='RUN_STARTED',diagnostic_source_payload_id=1",
            "diagnostic_observed_at=now(),diagnostic_kind='FETCHED',diagnostic_source_payload_id=-1",
            "diagnostic_observed_at=now(),diagnostic_kind='UNKNOWN'",
        ).forEach { invalid ->
            assertThatThrownBy { jdbc.update("UPDATE bid_notice_enrichment_statuses SET $invalid") }
                .isInstanceOf(DataIntegrityViolationException::class.java)
        }
        assertThat(
            jdbc
                .queryForMap(
                    "SELECT restriction_has_rows_count,restriction_no_rows_count,restriction_failed_item_count FROM nara_collection_run_operations",
                ).values,
        ).containsOnlyNulls()
        listOf(
            "restriction_has_rows_count=0",
            "restriction_has_rows_count=0,restriction_no_rows_count=0,restriction_failed_item_count=-1",
            "restriction_has_rows_count=1,restriction_no_rows_count=1,restriction_failed_item_count=0",
        ).forEach { invalid ->
            assertThatThrownBy {
                jdbc.update("UPDATE nara_collection_run_operations SET $invalid")
            }.isInstanceOf(DataIntegrityViolationException::class.java)
        }
        jdbc.update(
            "UPDATE nara_collection_run_operations SET restriction_has_rows_count=1,restriction_no_rows_count=0,restriction_failed_item_count=9",
        )
        assertThat(
            jdbc.queryForObject("SELECT restriction_failed_item_count FROM nara_collection_run_operations", Int::class.java),
        ).isEqualTo(9)
        jdbc.update("UPDATE bid_notice_enrichment_statuses SET diagnostic_observed_at=now(),diagnostic_kind='RUN_STARTED'")
        assertThat(jdbc.queryForMap("SELECT diagnostic_kind,diagnostic_source_payload_id FROM bid_notice_enrichment_statuses"))
            .containsEntry("diagnostic_kind", "RUN_STARTED")
            .containsEntry("diagnostic_source_payload_id", null)
    }
}
