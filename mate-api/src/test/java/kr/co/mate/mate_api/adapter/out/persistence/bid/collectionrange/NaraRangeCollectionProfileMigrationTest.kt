package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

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
class NaraRangeCollectionProfileMigrationTest {
    @Test
    fun `V121 preserves old requests and fixes purpose across request and attempt`() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(120)
        val postgres = server.container
        val jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        jdbc.update("INSERT INTO nara_range_collection_actor_guards(actor) VALUES ('profile-migration')")
        jdbc.update(
            """
            INSERT INTO nara_range_collection_requests
            (request_key,body_fingerprint,actor,accepted_at,status,mode,page_size,reason,force_confirmed,
             window_start,window_end_exclusive,selected_seconds,accepted_seconds,excluded_seconds,conflicting_seconds,
             selected_interval_count,accepted_interval_count,excluded_interval_count,conflicting_interval_count,
             target_count,selection_fully_scheduled)
            VALUES ('00000000-0000-0000-0000-000000000001',repeat('a',64),'profile-migration',now(),'ACCEPTED',
             'FORCE',10,'migration',true,'2026-09-01 01:00Z','2026-09-01 01:30Z',1800,1800,0,0,1,1,0,0,1,true)
            """.trimIndent(),
        )
        val requestId = jdbc.queryForObject("SELECT id FROM nara_range_collection_requests", Long::class.javaObjectType)!!
        val targetId =
            jdbc.queryForObject(
                """
                INSERT INTO nara_range_collection_targets
                (request_id,ordinal,window_start,window_end_exclusive,status,queue_deadline_at)
                VALUES (?,0,'2026-09-01 01:00Z','2026-09-01 01:30Z','QUEUED',now()+interval '1 day') RETURNING id
                """.trimIndent(),
                Long::class.javaObjectType,
                requestId,
            )!!
        jdbc.update(
            """
            INSERT INTO nara_range_collection_attempts
            (request_id,target_id,window_start,window_end_exclusive,page_size,queue_deadline_at,attempt_number,prepared_at,status)
            VALUES (?,?,'2026-09-01 01:00Z','2026-09-01 01:30Z',10,now()+interval '1 day',1,now(),'PREPARED')
            """.trimIndent(),
            requestId,
            targetId,
        )
        val before = jdbc.queryForMap("SELECT * FROM nara_range_collection_requests")
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("121"))
            .load()
            .migrate()
        val after = jdbc.queryForMap("SELECT * FROM nara_range_collection_requests")
        assertThat(after.filterKeys { it != "collection_profile" }).isEqualTo(before)
        assertThat(after["collection_profile"]).isEqualTo("LIST_ONLY")
        assertThat(jdbc.queryForObject("SELECT collection_profile FROM nara_range_collection_attempts", String::class.java))
            .isEqualTo("LIST_ONLY")
        assertThatThrownBy {
            jdbc.update("UPDATE nara_range_collection_requests SET collection_profile='LIST_WITH_DETAILS'")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update("UPDATE nara_range_collection_attempts SET collection_profile='LIST_WITH_DETAILS'")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                """
                INSERT INTO nara_range_collection_attempts
                (request_id,target_id,window_start,window_end_exclusive,page_size,queue_deadline_at,
                 attempt_number,prepared_at,status,collection_profile)
                VALUES (?,?,'2026-09-01 01:00Z','2026-09-01 01:30Z',10,now()+interval '1 day',2,now(),'PREPARED','LIST_WITH_DETAILS')
                """.trimIndent(),
                requestId,
                targetId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
