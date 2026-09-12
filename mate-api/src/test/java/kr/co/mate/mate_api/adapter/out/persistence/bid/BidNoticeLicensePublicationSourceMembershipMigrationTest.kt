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
class BidNoticeLicensePublicationSourceMembershipMigrationTest {
    @Test
    fun `V120 preserves legacy identity and constrains recorded membership`() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(119)
        val postgres = server.container
        val jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        val notice =
            jdbc.queryForObject(
                """
                INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) VALUES ('MEMBER-MIG','00','test','CONSTRUCTION','NORMAL')
                RETURNING id
                """.trimIndent(),
                Long::class.javaObjectType,
            )!!
        val run =
            jdbc.queryForObject(
                """
                INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end) VALUES
                ('membership-mig','INCREMENTAL',now(),now()) RETURNING id
                """.trimIndent(),
                Long::class.javaObjectType,
            )!!
        val job =
            jdbc.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs(collection_run_id,collection_operation,payload_type,
                request_key,status,processing_attempt_count,item_count,succeeded_item_count,failed_item_count,
                excluded_item_count)
                VALUES (?,'LICENSE_LIMIT','LICENSE_LIMIT','membership-job','PROCESSED',1,1,1,0,0) RETURNING id
                """.trimIndent(),
                Long::class.javaObjectType,
                run,
            )!!
        val source =
            jdbc.queryForObject(
                """
                INSERT INTO bid_notice_license_limit_source_payloads(processing_job_id,source,operation,request_key,
                request_params,payload_json,fetched_at,item_count,collection_run_id,collection_operation,
                request_scope)
                VALUES (?,'NARA','getBidPblancListInfoLicenseLimit','membership-source','{}','{}',now(),1,?,'LICENSE_LIMIT','WINDOW')
                RETURNING id
                """.trimIndent(),
                Long::class.javaObjectType,
                job,
                run,
            )!!
        jdbc.update(
            """
            INSERT INTO bid_notice_license_limit_publications(bid_notice_id,outcome,collection_run_id,source_payload_id,published_at)
            VALUES (?,'HAS_ROWS',?,?,now())
            """.trimIndent(),
            notice,
            run,
            source,
        )
        val before = jdbc.queryForMap("SELECT * FROM bid_notice_license_limit_publications")
        Flyway
            .configure()
            .dataSource(
                jdbc.dataSource,
            ).locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("120"))
            .load()
            .migrate()
        val after = jdbc.queryForMap("SELECT * FROM bid_notice_license_limit_publications")
        assertThat(after["selected_source_count"]).isNull()
        assertThat(after.filterKeys { it != "selected_source_count" }).isEqualTo(before)
        assertThat(jdbc.queryForList("SELECT * FROM bid_notice_license_limit_publication_sources")).isEmpty()
        listOf(0, -1).forEach { invalid ->
            assertThatThrownBy {
                jdbc.update("UPDATE bid_notice_license_limit_publications SET selected_source_count=?", invalid)
            }.isInstanceOf(DataIntegrityViolationException::class.java)
        }
        jdbc.update("UPDATE bid_notice_license_limit_publications SET selected_source_count=1")
        jdbc.update("INSERT INTO bid_notice_license_limit_publication_sources VALUES (?,?)", notice, source)
        assertThatThrownBy {
            jdbc.update("INSERT INTO bid_notice_license_limit_publication_sources VALUES (?,?)", notice, source)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update("INSERT INTO bid_notice_license_limit_publication_sources VALUES (?,-1)", notice)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        val secondJob =
            jdbc.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs(collection_run_id,collection_operation,payload_type,
                request_key,status,processing_attempt_count,item_count,succeeded_item_count,failed_item_count,
                excluded_item_count)
                VALUES (?,'LICENSE_LIMIT','LICENSE_LIMIT','membership-job-2','PROCESSED',1,1,1,0,0) RETURNING id
                """.trimIndent(),
                Long::class.javaObjectType,
                run,
            )!!
        val secondSource =
            jdbc.queryForObject(
                """
                INSERT INTO bid_notice_license_limit_source_payloads(processing_job_id,source,operation,request_key,
                request_params,payload_json,fetched_at,item_count,collection_run_id,collection_operation,
                request_scope)
                VALUES (?,'NARA','getBidPblancListInfoLicenseLimit','membership-source-2','{}','{}',now(),1,?,'LICENSE_LIMIT','WINDOW')
                RETURNING id
                """.trimIndent(),
                Long::class.javaObjectType,
                secondJob,
                run,
            )!!
        jdbc.update("UPDATE bid_notice_license_limit_publications SET selected_source_count=2")
        jdbc.update("INSERT INTO bid_notice_license_limit_publication_sources VALUES (?,?)", notice, secondSource)
        assertThatThrownBy {
            jdbc.update("DELETE FROM bid_notice_license_limit_source_payloads WHERE id=?", secondSource)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update("UPDATE bid_notice_license_limit_publications SET outcome='NO_ROWS',source_payload_id=NULL")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        jdbc.update("UPDATE bid_notice_license_limit_publications SET outcome='NO_ROWS',source_payload_id=NULL,selected_source_count=0")
        jdbc.update("DELETE FROM bid_notice_license_limit_publications WHERE bid_notice_id=?", notice)
        assertThat(jdbc.queryForList("SELECT * FROM bid_notice_license_limit_publication_sources")).isEmpty()
    }
}
