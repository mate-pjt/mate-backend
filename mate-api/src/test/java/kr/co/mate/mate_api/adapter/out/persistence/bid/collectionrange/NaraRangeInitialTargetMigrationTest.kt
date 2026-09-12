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
class NaraRangeInitialTargetMigrationTest {
    @Test fun `V122 preserves real recheck due and allows only explicit initial null due`() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(121)
        val postgres = server.container
        val jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        jdbc.update(
            """
            INSERT INTO nara_collection_runs
            (id,collection_run_key,collection_mode,window_start,window_end,status,started_at)
            VALUES (1,'initial-migration','MANUAL_REPAIR','2026-09-01 01:00Z','2026-09-01 01:01Z','RUNNING','2026-09-10 00:00Z')
            """.trimIndent(),
        )
        for (id in 1..3) {
            jdbc.update(
                """
                INSERT INTO bid_notices(id,bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,created_at,updated_at)
                VALUES (?,?,'000','initial migration','CONSTRUCTION','NORMAL','2026-09-01 01:00Z','2026-09-01 01:00Z')
                """.trimIndent(),
                id,
                "INITIAL-MIG-$id",
            )
        }
        jdbc.update(
            """
            INSERT INTO bid_notice_base_amount_collection_run_targets
            (collection_run_id,bid_notice_id,target_type,business_type,selected_next_check_at,request_key,created_at,updated_at)
            VALUES (1,1,'BASE_AMOUNT','CONSTRUCTION','2026-09-10 01:00Z','old-base','2026-09-10 00:00Z','2026-09-10 00:00Z')
            """.trimIndent(),
        )
        insertSummary(jdbc, 1, "old-summary")
        val beforeBase = jdbc.queryForMap("SELECT * FROM bid_notice_base_amount_collection_run_targets")
        val beforeSummary = jdbc.queryForMap("SELECT * FROM bid_notice_result_collection_targets")
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("122"))
            .load()
            .migrate()
        val afterBase = jdbc.queryForMap("SELECT * FROM bid_notice_base_amount_collection_run_targets")
        assertThat(afterBase.filterKeys { it !in setOf("selection_origin", "selected_at") }).isEqualTo(beforeBase)
        assertThat(afterBase["selection_origin"]).isEqualTo("RECHECK")
        assertThat(afterBase["selected_at"]).isEqualTo(beforeBase["created_at"])
        val afterSummary = jdbc.queryForMap("SELECT * FROM bid_notice_result_collection_targets")
        assertThat(afterSummary.filterKeys { it !in setOf("summary_selection_origin", "summary_selected_at") }).isEqualTo(beforeSummary)
        assertThat(afterSummary["summary_selection_origin"]).isEqualTo("RECHECK")
        assertThat(afterSummary["summary_selected_at"]).isEqualTo(beforeSummary["created_at"])

        jdbc.update(
            """
            INSERT INTO bid_notice_base_amount_collection_run_targets
            (collection_run_id,bid_notice_id,target_type,business_type,selected_next_check_at,selection_origin,selected_at,request_key)
            VALUES (1,2,'BASE_AMOUNT','CONSTRUCTION',NULL,'INITIAL','2026-09-10 00:00Z','initial-base')
            """.trimIndent(),
        )
        jdbc.update(
            """
            INSERT INTO bid_notice_result_collection_targets
            (collection_run_id,target_stage,source_operation,bid_notice_id,business_type,direct_request_key,
             summary_selection_origin,summary_selected_at)
            VALUES (1,'SUMMARY','GET_OPENG_RESULT_LIST_INFO_CNSTWK',2,'CONSTRUCTION','initial-summary','INITIAL','2026-09-10 00:00Z')
            """.trimIndent(),
        )
        assertThatThrownBy {
            jdbc.update(
                """
                UPDATE bid_notice_base_amount_collection_run_targets
                SET selected_next_check_at=now() WHERE request_key='initial-base'
                """.trimIndent(),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                """
                UPDATE bid_notice_base_amount_collection_run_targets
                SET selected_next_check_at=NULL WHERE request_key='old-base'
                """.trimIndent(),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                """
                UPDATE bid_notice_result_collection_targets SET recheck_phase='OPENING_RESULT',selected_next_check_at=now()
                WHERE direct_request_key='initial-summary'
                """.trimIndent(),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                """
                UPDATE bid_notice_result_collection_targets
                SET selected_next_check_at=NULL WHERE direct_request_key='old-summary'
                """.trimIndent(),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                """
                UPDATE bid_notice_result_collection_targets
                SET summary_selection_origin=NULL WHERE direct_request_key='initial-summary'
                """.trimIndent(),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        // 기존 RECHECK writer가 새 필드를 보내지 않아도 실제 due/phase를 가진 동일 계약으로 저장된다.
        insertSummary(jdbc, 3, "new-recheck-summary")
        assertThat(
            jdbc.queryForObject(
                """
                SELECT summary_selection_origin FROM bid_notice_result_collection_targets WHERE direct_request_key='new-recheck-summary'
                """.trimIndent(),
                String::class.java,
            ),
        ).isEqualTo("RECHECK")
        jdbc.update(
            """
            INSERT INTO nara_range_initial_target_snapshots
            (collection_run_id,phase,selected_at,notice_count,selected_target_count,blocked_notice_count)
            VALUES (1,'A_VALUE',now(),0,0,0)
            """.trimIndent(),
        )
        assertThatThrownBy {
            jdbc.update("UPDATE nara_range_initial_target_snapshots SET selected_target_count=1 WHERE collection_run_id=1")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertSummary(
        jdbc: JdbcTemplate,
        noticeId: Int,
        key: String,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_result_collection_targets
            (collection_run_id,target_stage,source_operation,bid_notice_id,business_type,
             recheck_phase,selected_next_check_at,direct_request_key,created_at,updated_at)
            VALUES (1,'SUMMARY','GET_OPENG_RESULT_LIST_INFO_CNSTWK',?,'CONSTRUCTION',
             'OPENING_RESULT','2026-09-10 01:00Z',?,'2026-09-10 00:00Z','2026-09-10 00:00Z')
            """.trimIndent(),
            noticeId,
            key,
        )
    }
}
