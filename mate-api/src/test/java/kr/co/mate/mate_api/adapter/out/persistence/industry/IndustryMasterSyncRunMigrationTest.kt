package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

@Testcontainers
class IndustryMasterSyncRunMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach fun reset() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(126)
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        jdbc.update(
            """INSERT INTO industry_source_payloads(source,operation,request_key,request_params,payload_json,fetched_at,status,item_count)
            VALUES ('NARA','getIndstrytyBaseLawrgltInfoList','legacy-same-date','{}','{}','2030-01-01T00:00:00Z','RECEIVED',0)""",
        )
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("128"))
            .load()
            .migrate()
    }

    @Test fun legacyDateDoesNotAssignMembershipAndOnlyThreeNewTablesExist() {
        val row = jdbc.queryForMap("SELECT sync_run_id,page_no,content_hash,published_processing_job_id FROM industry_source_payloads")
        assertThat(row.values).containsOnlyNulls()
        assertThat(
            jdbc.queryForObject(
                """SELECT count(*) FROM information_schema.tables WHERE table_schema='public'
            AND table_name IN ('industry_master_sync_runs','industry_source_payload_job_links','industry_source_payload_item_failures')""",
                Int::class.java,
            ),
        ).isEqualTo(3)
        assertThatThrownBy { jdbc.update("UPDATE industry_source_payloads SET page_no=1") }.hasStackTraceContaining("immutable")
    }

    @Test fun fixedFullScopeAndRegistrationIdentityAreDatabaseContracts() {
        assertThatThrownBy {
            insert("PARTIAL")
        }.rootCause().isInstanceOfSatisfying(java.sql.SQLException::class.java) { assertThat(it.sqlState).isEqualTo("23514") }
        val id = insert("FULL")
        assertThatThrownBy { jdbc.update("UPDATE industry_master_sync_runs SET num_of_rows=3 WHERE id=?", id) }
            .hasStackTraceContaining("immutable")
        assertThatThrownBy { jdbc.update("UPDATE industry_master_sync_runs SET total_count=3,expected_page_count=1 WHERE id=?", id) }
            .rootCause()
            .isInstanceOfSatisfying(java.sql.SQLException::class.java) { assertThat(it.sqlState).isEqualTo("23514") }
        jdbc.update("UPDATE industry_master_sync_runs SET total_count=3,expected_page_count=2 WHERE id=?", id)
        assertThatThrownBy { jdbc.update("UPDATE industry_master_sync_runs SET total_count=4 WHERE id=?", id) }
            .hasStackTraceContaining("immutable")
    }

    @Test fun appliedStatusCannotBeCommittedWithoutEveryCurrentTerminalPage() {
        val id = insert("FULL")
        assertThatThrownBy {
            jdbc.update(
                """UPDATE industry_master_sync_runs SET total_count=1,expected_page_count=1,status='APPLIED',
            validation_revision=0,parser_contract_version='industry-master-v2',manifest_digest=repeat('a',64),
            final_unresolved_item_count=0,final_deferred_relation_item_count=0,resolved_name_count=0,
            added_relation_count=0,updated_relation_count=0,deactivated_relation_count=0,validated_at=now(),applied_at=now()
            WHERE id=?""",
                id,
            )
        }.rootCause().isInstanceOfSatisfying(java.sql.SQLException::class.java) { assertThat(it.sqlState).isEqualTo("23514") }
        assertThat(
            jdbc.queryForObject("SELECT status FROM industry_master_sync_runs WHERE id=?", String::class.java, id),
        ).isEqualTo("INCOMPLETE")
    }

    private fun insert(scope: String): Long =
        jdbc.queryForObject(
            """INSERT INTO industry_master_sync_runs
        (producer_run_key,scope,first_page_no,num_of_rows,source,operation,request_params,created_at,updated_at)
        VALUES (gen_random_uuid()::text,?,1,2,'NARA','getIndstrytyBaseLawrgltInfoList','{"type":"json"}',now(),now()) RETURNING id""",
            Long::class.java,
            scope,
        )!!

    private companion object {
        @Container @JvmStatic
        val postgres: PostgreSQLContainer = SharedPostgresTestServers.migration.container
    }
}
