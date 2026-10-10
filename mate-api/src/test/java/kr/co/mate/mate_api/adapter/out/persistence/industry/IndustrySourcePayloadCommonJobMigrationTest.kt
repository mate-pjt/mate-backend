package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

@Testcontainers
class IndustrySourcePayloadCommonJobMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun reset() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(126)
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
    }

    @Test
    fun migration_preservesStatesOriginalTimeAndUnknownActualCounts() {
        val received = insert("RECEIVED", 2, 0, 0, false)
        val processed = insert("PROCESSED", 3, 3, 0, true)
        val failed = insert("FAILED", 2, 0, 1, true)
        val before = jdbc.queryForList("SELECT id,payload_json,fetched_at,created_at,updated_at FROM industry_source_payloads ORDER BY id")
        migrate()
        assertThat(
            jdbc.queryForList("SELECT id,payload_json,fetched_at,created_at,updated_at FROM industry_source_payloads ORDER BY id"),
        ).isEqualTo(before)
        val rows =
            jdbc.queryForList(
                """SELECT r.id,j.status,j.item_count,j.succeeded_item_count,j.failed_item_count,j.processing_attempt_count,
            l.origin,l.parser_contract_version,l.saved_master_item_count,l.inserted_master_count
            FROM industry_source_payloads r JOIN nara_source_payload_processing_jobs j ON j.id=r.current_processing_job_id
            JOIN industry_source_payload_job_links l ON l.processing_job_id=j.id ORDER BY r.id""",
            )
        assertThat(rows.map { it["id"] }).containsExactly(received, processed, failed)
        assertThat(rows.map { it["status"] }).containsExactly("RECEIVED", "PROCESSED", "FAILED")
        assertThat(rows.map { it["succeeded_item_count"] }).containsExactly(0, 3, 0)
        assertThat(rows.map { it["failed_item_count"] }).containsExactly(0, 0, 1)
        assertThat(rows.map { it["processing_attempt_count"] }).containsExactly(0, 1, 1)
        assertThat(rows.map { it["saved_master_item_count"] }).containsOnlyNulls()
        assertThat(rows.map { it["inserted_master_count"] }).containsOnlyNulls()
        assertThat(rows.map { it["parser_contract_version"] }).containsOnly("legacy-unversioned")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM industry_source_payload_item_failures", Int::class.java)).isZero()
    }

    @Test
    fun inconsistentLegacyCounts_failClosedAndKeepOriginalSchema() {
        insert("PROCESSED", 3, 2, 0, true)
        assertThatThrownBy { migrate() }.hasStackTraceContaining("23514")
        assertThat(jdbc.queryForObject("SELECT status FROM industry_source_payloads", String::class.java)).isEqualTo("PROCESSED")
        assertThat(jdbc.queryForObject("SELECT to_regclass('industry_source_payload_job_links')", String::class.java)).isNull()
    }

    @Test
    fun missingLegacyCompletionTime_isNotInvented() {
        insert("FAILED", 1, 0, 1, false)
        assertThatThrownBy { migrate() }.hasStackTraceContaining("23514")
    }

    @Test
    fun globalJobKeyCollision_doesNotReuseOtherType() {
        val id = insert("RECEIVED", 0, 0, 0, false)
        jdbc.update(
            "INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status) VALUES ('PARTICIPATION_REGION',?,'RECEIVED')",
            "industry-master:legacy:$id",
        )
        assertThatThrownBy { migrate() }.hasStackTraceContaining("23514")
    }

    @Test
    fun migratedTerminalJobAndRawCannotBeChanged() {
        val id = insert("PROCESSED", 1, 1, 0, true)
        migrate()
        assertThatThrownBy {
            jdbc.update("UPDATE industry_source_payloads SET fetched_at=now() WHERE id=?", id)
        }.hasStackTraceContaining("immutable")
        assertThatThrownBy {
            jdbc.update("UPDATE nara_source_payload_processing_jobs SET status='RECEIVED' WHERE payload_type='INDUSTRY_MASTER'")
        }.hasStackTraceContaining("immutable")
        assertThatThrownBy {
            jdbc.update("UPDATE industry_source_payload_job_links SET parser_contract_version='industry-master-v2'")
        }.hasStackTraceContaining("immutable")
    }

    @ParameterizedTest
    @ValueSource(strings = ["PARTICIPATION_REGION", "BID_NOTICE_LIST", "LICENSE_LIMIT", "BASE_AMOUNT", "PURCHASE_ITEM", "BID_RESULT"])
    fun migratedSchema_preservesOriginalSixTypesPartialSuccessRule(type: String) {
        migrate()
        val run =
            jdbc.queryForObject(
                """INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end,status,started_at)
            VALUES (gen_random_uuid()::text,'INCREMENTAL',now()-interval '1 minute',now(),'RUNNING',now()) RETURNING id""",
                Long::class.java,
            )!!

        fun insertPartial(success: Int) =
            jdbc.update(
                """INSERT INTO nara_source_payload_processing_jobs
            (payload_type,request_key,status,item_count,succeeded_item_count,failed_item_count,processing_attempt_count,processed_at,
             collection_run_id,collection_operation,business_type,query_type)
            VALUES (?,gen_random_uuid()::text,'PARTIALLY_PROCESSED',?, ?,1,1,now(),?,?,?,?)""",
                type,
                success + 1,
                success,
                run,
                type,
                if (type in setOf("BID_NOTICE_LIST", "PURCHASE_ITEM", "BASE_AMOUNT")) "GOODS" else null,
                if (type in setOf("BID_NOTICE_LIST", "PURCHASE_ITEM")) "REGISTERED_AT" else null,
            )
        assertThat(insertPartial(1)).isEqualTo(1)
        if (type == "PURCHASE_ITEM") {
            assertThat(insertPartial(0)).isEqualTo(1)
        } else {
            assertThatThrownBy { insertPartial(0) }
                .rootCause()
                .isInstanceOfSatisfying(java.sql.SQLException::class.java) {
                    assertThat(it.sqlState).isEqualTo("23514")
                    assertThat(it.message).contains("chk_nara_source_payload_jobs_partial_counts")
                }
        }
    }

    @Test
    fun bothMigrations_preservePriorRelationsMarkersSnapshotForeignKeysAndImmutableCutoff() {
        val raw = insert("PROCESSED", 1, 1, 0, true)
        val source =
            jdbc.queryForObject(
                "INSERT INTO industries(code,name) VALUES ('M260OLD','old source') RETURNING id",
                Long::class.java,
            )!!
        val relation =
            jdbc.queryForObject(
                """INSERT INTO industry_inclusion_relations(source_industry_id,source_payload_id,sequence_no,included_industry_code,included_industry_name)
            VALUES (?,?,1,'M260INCLUDED','old included') RETURNING id""",
                Long::class.java,
                source,
                raw,
            )!!
        jdbc.update(
            "INSERT INTO industry_inclusion_relation_sync_versions(source_industry_id,source_payload_id,relation_count) VALUES (?,?,1)",
            source,
            raw,
        )
        jdbc.update(
            """WITH j AS (
                INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status,item_count,succeeded_item_count,processing_attempt_count,processed_at)
                VALUES ('LICENSE_LIMIT','mat260-old-job','PROCESSED',1,1,1,now()) RETURNING id
            ), p AS (
                INSERT INTO bid_notice_license_limit_source_payloads
                    (processing_job_id,source,operation,request_key,request_params,payload_json,fetched_at,item_count,raw_bid_ntce_no,raw_bid_ntce_ord,request_scope)
                SELECT id,'NARA','getBidPblancListInfoLicenseLimit','mat260-old-raw','{}','{}',now(),1,'MAT260OLD','00','BID_NOTICE' FROM j RETURNING id
            ), b AS (
                INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status)
                VALUES ('MAT260OLD','00','synthetic old notice','CONSTRUCTION','NORMAL') RETURNING id
            ), g AS (
                INSERT INTO bid_notice_license_limit_groups(bid_notice_id,source_payload_id,group_no,raw_bid_ntce_no,raw_bid_ntce_ord)
                SELECT b.id,p.id,1,'MAT260OLD','00' FROM b,p RETURNING id,source_payload_id
            ), r AS (
                INSERT INTO bid_notice_license_limit_requirements
                    (group_id,source_payload_id,sequence_no,required_industry_id,parsed_license_name,parsed_license_code,mapping_status)
                SELECT id,source_payload_id,1,?,'old source','M260OLD','MATCHED_BY_CODE' FROM g RETURNING id
            ) INSERT INTO bid_notice_license_limit_inclusion_snapshots
                (requirement_id,industry_inclusion_relation_id,industry_source_payload_id,industry_code,industry_name,reference_status)
                SELECT id,?,?,'M260INCLUDED','old included','LEGACY_COMPATIBLE' FROM r""",
            source,
            relation,
            raw,
        )
        val tablesBefore =
            jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema='public'",
                String::class.java,
            )
        val preservedTables =
            listOf(
                "industry_inclusion_relation_sync_versions",
                "industry_inclusion_relation_sync_state",
                "bid_notices",
                "bid_notice_license_limit_source_payloads",
                "bid_notice_license_limit_requirements",
                "bid_notice_license_limit_inclusion_snapshots",
                "nara_source_payload_processing_jobs",
            )
        val before = preservedTables.associateWith { jdbc.queryForList("SELECT * FROM $it ORDER BY 1") }
        val relationBefore =
            jdbc.queryForMap(
                "SELECT id,source_industry_id,source_payload_id,sequence_no,included_industry_code,included_industry_name,created_at,updated_at,deleted_at FROM industry_inclusion_relations",
            )
        migrate("128")
        preservedTables.forEach { table ->
            val rows = jdbc.queryForList("SELECT * FROM $table ORDER BY 1")
            if (table == "nara_source_payload_processing_jobs") {
                assertThat(rows.filter { it["payload_type"] == "LICENSE_LIMIT" }).isEqualTo(before[table])
            } else {
                assertThat(rows).isEqualTo(before[table])
            }
        }
        assertThat(
            jdbc.queryForMap(
                "SELECT id,source_industry_id,source_payload_id,sequence_no,included_industry_code,included_industry_name,created_at,updated_at,deleted_at FROM industry_inclusion_relations",
            ),
        ).isEqualTo(relationBefore)
        val tablesAfter =
            jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema='public'",
                String::class.java,
            )
        assertThat(tablesAfter - tablesBefore.toSet()).containsExactlyInAnyOrder(
            "industry_master_sync_runs",
            "industry_source_payload_job_links",
            "industry_source_payload_item_failures",
        )
        for (statement in listOf(
            "UPDATE industry_inclusion_relation_sync_state SET pre_marker_payload_id_cutoff=999",
            "DELETE FROM industry_inclusion_relation_sync_state",
        )) {
            assertThatThrownBy { jdbc.update(statement) }
                .rootCause()
                .isInstanceOfSatisfying(java.sql.SQLException::class.java) { assertThat(it.sqlState).isEqualTo("55000") }
        }
        assertThatThrownBy { jdbc.update("UPDATE bid_notice_license_limit_inclusion_snapshots SET industry_source_payload_id=?", raw + 1) }
            .rootCause()
            .isInstanceOfSatisfying(java.sql.SQLException::class.java) { assertThat(it.sqlState).isEqualTo("23503") }
    }

    private fun insert(
        status: String,
        items: Int,
        success: Int,
        failed: Int,
        completed: Boolean,
    ): Long =
        jdbc.queryForObject(
            """INSERT INTO industry_source_payloads(source,operation,request_key,request_params,payload_json,fetched_at,status,
                item_count,processed_item_count,failed_item_count,processed_at,error_message)
                VALUES ('NARA','getIndstrytyBaseLawrgltInfoList',gen_random_uuid()::text,'{}','{"synthetic":"preserve"}',
                '2020-01-02T03:04:05Z',?,?,?,?,CASE WHEN ? THEN '2020-01-02T04:00:00Z'::timestamptz END,'safe historical fixture')
                RETURNING id""",
            Long::class.java,
            status,
            items,
            success,
            failed,
            completed,
        )!!

    private fun migrate(target: String = "127") {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion(target))
            .load()
            .migrate()
    }

    private companion object {
        @Container @JvmStatic
        val postgres: PostgreSQLContainer = SharedPostgresTestServers.migration.container
    }
}
