package kr.co.mate.mate_api.adapter.out.persistence.nara

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Timestamp
import java.time.OffsetDateTime

@Testcontainers
class BidNoticeDisplayMetadataBackfillMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate =
            JdbcTemplate(
                DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password),
            )
        SharedPostgresTestServers.migration.resetMigrationDatabase(54)
    }

    @Test
    @DisplayName("V55는 보존된 최신 원문에서 공고일, 계약 방식, 공사 지역을 복구한다")
    fun migrate_legacyConstructionNotice_backfillsDisplayMetadata() {
        val noticeId = insertNotice(contractMethod = null, orderingRegionName = "기타(API 추가조회 필요)")
        val runId = insertRun()
        val payloadId = insertPayload(runId)
        linkNotice(runId, noticeId, payloadId)

        flyway().migrate()

        val row =
            jdbcTemplate.queryForMap(
                """
                SELECT notice_published_at, bid_qualification_registration_deadline_at,
                       contract_method, successful_bid_method, ordering_region_name
                FROM bid_notices
                WHERE id = ?
                """.trimIndent(),
                noticeId,
            )
        assertThat((row["notice_published_at"] as Timestamp).toInstant())
            .isEqualTo(OffsetDateTime.parse("2026-08-12T14:09:39+09:00").toInstant())
        assertThat((row["bid_qualification_registration_deadline_at"] as Timestamp).toInstant())
            .isEqualTo(OffsetDateTime.parse("2026-08-12T18:00:00+09:00").toInstant())
        assertThat(row["contract_method"]).isEqualTo("PRIVATE")
        assertThat(row["successful_bid_method"]).isEqualTo("최저가")
        assertThat(row["ordering_region_name"]).isEqualTo("경상남도 밀양시")
    }

    @Test
    @DisplayName("V55는 이미 확정된 공고 표시값을 과거 원문으로 덮어쓰지 않는다")
    fun migrate_noticeWithExistingValues_preservesExistingMetadata() {
        val noticeId = insertNotice(contractMethod = "GENERAL", orderingRegionName = "기존 공사 지역")
        val runId = insertRun()
        val payloadId = insertPayload(runId)
        linkNotice(runId, noticeId, payloadId)

        flyway().migrate()

        val row =
            jdbcTemplate.queryForMap(
                "SELECT contract_method, ordering_region_name FROM bid_notices WHERE id = ?",
                noticeId,
            )
        assertThat(row["contract_method"]).isEqualTo("GENERAL")
        assertThat(row["ordering_region_name"]).isEqualTo("기존 공사 지역")
    }

    @Test
    @DisplayName("V55는 형식만 맞는 잘못된 달력·시각 값을 null로 처리하고 나머지 표시값을 복구한다")
    fun migrate_invalidCalendarAndTimeValues_skipsInvalidTimestampsAndBackfillsOtherMetadata() {
        val noticeId = insertNotice(contractMethod = null, orderingRegionName = "기타(API 추가조회 필요)")
        val runId = insertRun()
        val payloadId =
            insertPayload(
                runId = runId,
                noticePublishedAt = "2026-02-31 14:09:39",
                qualificationDeadlineAt = "2026-08-12 25:99:00",
            )
        linkNotice(runId, noticeId, payloadId)

        flyway().migrate()

        val row =
            jdbcTemplate.queryForMap(
                """
                SELECT notice_published_at, bid_qualification_registration_deadline_at,
                       contract_method, successful_bid_method, ordering_region_name
                FROM bid_notices
                WHERE id = ?
                """.trimIndent(),
                noticeId,
            )
        assertThat(row["notice_published_at"]).isNull()
        assertThat(row["bid_qualification_registration_deadline_at"]).isNull()
        assertThat(row["contract_method"]).isEqualTo("PRIVATE")
        assertThat(row["successful_bid_method"]).isEqualTo("최저가")
        assertThat(row["ordering_region_name"]).isEqualTo("경상남도 밀양시")
    }

    private fun insertNotice(
        contractMethod: String?,
        orderingRegionName: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices (
                    bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status,
                    contract_method, ordering_region_name
                ) VALUES ('R26BK01679103', '000', '한발대비 송수관로 설치공사', 'CONSTRUCTION', 'NORMAL', ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                contractMethod,
                orderingRegionName,
            ),
        )

    private fun insertRun(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs (
                    collection_run_key, collection_mode, window_start, window_end, status, started_at
                ) VALUES ('V55-BACKFILL-RUN', 'INCREMENTAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RUNNING', CURRENT_TIMESTAMP)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
            ),
        )

    private fun insertPayload(
        runId: Long,
        noticePublishedAt: String = "2026-08-12 14:09:39",
        qualificationDeadlineAt: String = "2026-08-12 18:00:00",
    ): Long {
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, query_type, business_type, status,
                        item_count, succeeded_item_count, collection_run_id, collection_operation, page_no
                    ) VALUES (
                        'BID_NOTICE_LIST', 'V55-BACKFILL-REQUEST', 'REGISTERED_AT', 'CONSTRUCTION', 'PROCESSED',
                        1, 1, ?, 'BID_NOTICE_LIST', 1
                    ) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    runId,
                ),
            )
        val payload =
            """
            {
              "response": {
                "body": {
                  "items": [{
                    "bidNtceNo": "R26BK01679103",
                    "bidNtceOrd": "000",
                    "bidNtceDt": "$noticePublishedAt",
                    "bidQlfctRgstDt": "$qualificationDeadlineAt",
                    "cntrctCnclsMthdNm": "수의계약",
                    "sucsfbidMthdNm": "최저가",
                    "cnstrtsiteRgnNm": "경상남도 밀양시"
                  }]
                }
              }
            }
            """.trimIndent()
        return requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_source_payloads (
                    source, operation, collection_mode, request_key, request_params,
                    payload_json, fetched_at, item_count, collection_run_id,
                    collection_operation, processing_job_id
                ) VALUES (
                    'NARA', 'getBidPblancListInfoCnstwkPPSSrch', 'INCREMENTAL', 'V55-BACKFILL-REQUEST', '{}'::jsonb,
                    ?::jsonb, CURRENT_TIMESTAMP, 1, ?, 'BID_NOTICE_LIST', ?
                ) RETURNING id
                """.trimIndent(),
                Long::class.java,
                payload,
                runId,
                jobId,
            ),
        )
    }

    private fun linkNotice(
        runId: Long,
        noticeId: Long,
        payloadId: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_notices (
                collection_run_id, bid_notice_id, bid_ntce_no, bid_ntce_ord, source_payload_id
            ) VALUES (?, ?, 'R26BK01679103', '000', ?)
            """.trimIndent(),
            runId,
            noticeId,
            payloadId,
        )
    }

    private fun flyway(target: String? = null): Flyway {
        val configuration =
            Flyway
                .configure()
                .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
                .locations(MIGRATION_LOCATION)
                .cleanDisabled(false)
        if (target != null) configuration.target(MigrationVersion.fromVersion(target))
        return configuration.load()
    }

    private companion object {
        private const val MIGRATION_LOCATION = "classpath:db/migration"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}
