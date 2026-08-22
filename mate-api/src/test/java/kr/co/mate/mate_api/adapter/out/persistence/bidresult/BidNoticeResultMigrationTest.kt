package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Timestamp
import java.time.Instant

@Testcontainers
class BidNoticeResultMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        SharedPostgresTestServers.migration.resetMigrationDatabase(40)
    }

    @Test
    @DisplayName("V41은 승인된 BID_RESULT 저장 구조 전체를 생성한다")
    fun migrate_v41_createsAllBidResultTables() {
        migrateTo(41)

        val tables =
            jdbcTemplate.queryForList(
                """
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name LIKE 'bid_notice_result%'
                """.trimIndent(),
                String::class.java,
            )

        assertThat(tables).contains(
            "bid_notice_results",
            "bid_notice_result_collection_targets",
            "bid_notice_result_collection_target_results",
            "bid_notice_result_detail_target_snapshots",
            "bid_notice_result_recheck_run_snapshots",
            "bid_notice_result_source_payloads",
            "bid_notice_result_source_payload_observations",
            "bid_notice_result_summary_discoveries",
            "bid_notice_result_target_payloads",
            "bid_notice_result_collection_failure_events",
            "bid_notice_result_source_failures",
            "bid_notice_result_participant_staging_rows",
            "bid_notice_result_reserve_price_staging_rows",
            "bid_notice_result_participants",
            "bid_notice_result_reserve_prices",
            "bid_notice_result_source_states",
            "bid_notice_result_recheck_states",
            "bid_notice_result_recheck_state_reservations",
        )
    }

    @Test
    @DisplayName("result key는 공고·분류·3자리 재입찰 회차의 활성 조합으로 유일하다")
    fun result_activeKey_enforcesThreeDigitFormatAndPartialUniqueness() {
        migrateTo(41)
        val noticeId = insertNotice()
        val firstId = insertResult(noticeId, "1", "001")

        assertThatThrownBy { insertResult(noticeId, "1", "01") }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertResult(noticeId, "1", "001") }
            .isInstanceOf(DataAccessException::class.java)

        jdbcTemplate.update(
            "UPDATE bid_notice_results SET deleted_at = ? WHERE id = ?",
            Timestamp.from(Instant.parse("2026-08-12T00:00:00Z")),
            firstId,
        )
        assertThat(insertResult(noticeId, "1", "001")).isPositive()
    }

    @Test
    @DisplayName("결과 상태와 음수가 불가능한 집계·금액·예비가격 경계를 DB가 강제한다")
    fun result_invalidStatusAndNumericBoundaries_areRejected() {
        migrateTo(41)
        val noticeId = insertNotice()

        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO bid_notice_results (bid_notice_id,bid_clsfc_no,rbid_no,result_status) VALUES (?,?,?,?)",
                noticeId,
                "1",
                "001",
                "UNKNOWN",
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO bid_notice_results (bid_notice_id,bid_clsfc_no,rbid_no,result_status,participant_count) VALUES (?,?,?,?,?)",
                noticeId,
                "1",
                "001",
                "OPENED",
                -1,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO bid_notice_results (bid_notice_id,bid_clsfc_no,rbid_no,result_status,declared_reserve_price_count) VALUES (?,?,?,?,?)",
                noticeId,
                "1",
                "001",
                "OPENED",
                16,
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    @Test
    @DisplayName("기존 공통 Job 제약은 BID_RESULT와 operation의 정확한 pair만 허용한다")
    fun processingJob_payloadOperationPair_rejectsMismatchedOperation() {
        migrateTo(41)
        val runId = insertRun()

        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO nara_source_payload_processing_jobs
                    (payload_type, request_key, status, item_count, collection_run_id, collection_operation, page_no)
                VALUES ('BID_RESULT', 'bad-pair', 'RECEIVED', 0, ?, 'BASE_AMOUNT', 1)
                """.trimIndent(),
                runId,
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    @Test
    @DisplayName("V75는 기존 failure를 보존하고 안전한 nullable 분류·회차 identity만 허용한다")
    fun migrate_v75_addsNullableFailureIdentityWithConstraints() {
        migrateTo(74)
        val payloadId = insertWindowSourcePayload(insertRun())
        jdbcTemplate.update(
            "INSERT INTO bid_notice_result_source_failures (source_payload_id,item_index,error_code,error_message,raw_item_json) VALUES (?,0,'LEGACY','legacy','{}'::jsonb)",
            payloadId,
        )

        migrateTo(75)

        val legacy =
            jdbcTemplate.queryForMap(
                "SELECT bid_clsfc_no, rbid_no FROM bid_notice_result_source_failures WHERE source_payload_id=?",
                payloadId,
            )
        assertThat(legacy["bid_clsfc_no"]).isNull()
        assertThat(legacy["rbid_no"]).isNull()
        assertThat(
            jdbcTemplate.update(
                "INSERT INTO bid_notice_result_source_failures (source_payload_id,item_index,bid_clsfc_no,rbid_no,error_code,error_message,raw_item_json) VALUES (?,1,'1','001','VALID','valid','{}'::jsonb)",
                payloadId,
            ),
        ).isEqualTo(1)
        listOf(
            "' ',NULL",
            "' 1',NULL",
            "'1','01'",
            "NULL,'001'",
        ).forEachIndexed { index, identity ->
            assertThatThrownBy {
                jdbcTemplate.update(
                    "INSERT INTO bid_notice_result_source_failures (source_payload_id,item_index,bid_clsfc_no,rbid_no,error_code,error_message,raw_item_json) VALUES (?,?,$identity,'INVALID','invalid','{}'::jsonb)",
                    payloadId,
                    index + 2,
                )
            }.isInstanceOf(DataAccessException::class.java)
        }
        val indexes =
            jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE schemaname='public' AND tablename='bid_notice_result_source_failures'",
                String::class.java,
            )
        assertThat(indexes).contains("idx_bn_result_failure_notice_clsfc_open")
    }

    private fun insertNotice(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                VALUES ('MAT67-MIGRATION', '00', '결과 저장 테스트', 'CONSTRUCTION', 'NORMAL')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
            ),
        )

    private fun insertResult(
        noticeId: Long,
        classificationNo: String,
        rebidNo: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status)
                VALUES (?, ?, ?, 'OPENED')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                noticeId,
                classificationNo,
                rebidNo,
            ),
        )

    private fun insertRun(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status)
                VALUES ('MAT67-MIGRATION-RUN', 'BACKFILL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RUNNING')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
            ),
        )

    private fun insertWindowSourcePayload(runId: Long): Long {
        val requestKey = "MAT132-MIGRATION-${System.nanoTime()}"
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "INSERT INTO nara_source_payload_processing_jobs (payload_type,request_key,status,item_count,collection_run_id,collection_operation,page_no) VALUES ('BID_RESULT',?,'PROCESSED',0,?,'BID_RESULT',1) RETURNING id",
                    Long::class.java,
                    requestKey,
                    runId,
                ),
            )
        return requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO bid_notice_result_source_payloads (processing_job_id,request_key,source,source_operation,request_scope,business_type,request_params,payload_json,fetched_at,collection_run_id,collection_operation,page_no,item_count) VALUES (?,?,'NARA','GET_OPENG_RESULT_LIST_INFO_CNSTWK','WINDOW','CONSTRUCTION','{}'::jsonb,'{}'::jsonb,CURRENT_TIMESTAMP,?,'BID_RESULT',1,0) RETURNING id",
                Long::class.java,
                jobId,
                requestKey,
                runId,
            ),
        )
    }

    private fun migrateTo(version: Int) {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .target(MigrationVersion.fromVersion(version.toString()))
            .load()
            .migrate()
    }

    private fun flyway(): Flyway =
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .cleanDisabled(false)
            .load()

    private companion object {
        private const val MIGRATION_LOCATION = "classpath:db/migration"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}
