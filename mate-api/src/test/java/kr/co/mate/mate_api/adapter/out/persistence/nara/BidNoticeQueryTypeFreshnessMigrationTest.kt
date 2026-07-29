package kr.co.mate.mate_api.adapter.out.persistence.nara

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.time.OffsetDateTime

@Testcontainers
class BidNoticeQueryTypeFreshnessMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate =
            JdbcTemplate(
                DriverManagerDataSource(
                    postgres.jdbcUrl,
                    postgres.username,
                    postgres.password,
                ),
            )
        flyway().clean()
        flyway(target = "25").migrate()
    }

    @DisplayName("V26은 문자열과 정수 공식 조회값을 역채움하고 기존 공고에 가짜 버전을 넣지 않는다")
    @Test
    fun migrate_validOfficialQueryTypes_backfillsJobsWithoutInventingSourceVersion() {
        insertBidNotice()
        insertJobWithPayload("string-1", """{"inqryDiv":"1"}""")
        insertJobWithPayload("number-1", """{"inqryDiv":1}""")
        insertJobWithPayload("string-2", """{"inqryDiv":"2"}""")
        insertJobWithPayload("number-3", """{"inqryDiv":3}""")

        flyway().migrate()

        assertThat(
            jdbcTemplate.queryForList(
                """
                SELECT query_type
                FROM nara_source_payload_processing_jobs
                ORDER BY request_key
                """.trimIndent(),
                String::class.java,
            ),
        ).containsExactly(
            "REGISTERED_AT",
            "CHANGED_AT",
            "REGISTERED_AT",
            "BID_NOTICE_NO",
        )
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT source_version_at FROM bid_notices WHERE bid_ntce_no = 'MIGRATION-1'",
                OffsetDateTime::class.java,
            ),
        ).isNull()
    }

    @DisplayName("V26은 변환할 수 없는 기존 inqryDiv가 한 건이라도 있으면 migration을 중단한다")
    @ParameterizedTest(name = "requestParams={0}")
    @ValueSource(
        strings = [
            "{}",
            """{"inqryDiv":null}""",
            """{"inqryDiv":true}""",
            """{"inqryDiv":1.0}""",
            """{"inqryDiv":[]}""",
            """{"inqryDiv":{}}""",
            """{"inqryDiv":" 1 "}""",
            """{"inqryDiv":4}""",
        ],
    )
    fun migrate_invalidQueryType_failsWithoutPartialSchema(requestParams: String) {
        insertJobWithPayload("invalid", requestParams)

        assertThatThrownBy {
            flyway().migrate()
        }.isInstanceOf(FlywayException::class.java)

        assertThat(columnNames("nara_source_payload_processing_jobs")).doesNotContain("query_type")
        assertThat(columnNames("bid_notices")).doesNotContain("source_version_at")
    }

    @DisplayName("V26은 공고 목록 Job과 연결된 원문이 없으면 migration을 중단한다")
    @Test
    fun migrate_bidNoticeListJobWithoutPayload_failsOneToOneContract() {
        insertJob("missing-payload", "BID_NOTICE_LIST")

        assertThatThrownBy {
            flyway().migrate()
        }.isInstanceOf(FlywayException::class.java)

        assertThat(columnNames("nara_source_payload_processing_jobs")).doesNotContain("query_type")
    }

    @DisplayName("V26 제약은 공고 목록 Job에만 조회 기준을 요구한다")
    @Test
    fun migrate_queryTypeConstraint_rejectsNullForListAndValueForOtherPayloads() {
        flyway().migrate()

        assertThatThrownBy {
            insertJob("list-null", "BID_NOTICE_LIST", queryType = null)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            insertJob("other-value", "PARTICIPATION_REGION", queryType = "REGISTERED_AT")
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        insertJob("other-null", "PARTICIPATION_REGION", queryType = null)
    }

    @DisplayName("같은 수집 실행과 페이지라도 조회 기준이 다르면 공존하고 같은 기준은 충돌한다")
    @Test
    fun migrate_bidNoticePageIndex_distinguishesQueryType() {
        flyway().migrate()
        val runId = insertCollectionRun()
        insertJob(
            requestKey = "registered-page",
            payloadType = "BID_NOTICE_LIST",
            queryType = "REGISTERED_AT",
            collectionRunId = runId,
            collectionOperation = "BID_NOTICE_LIST",
            pageNo = 1,
        )
        insertJob(
            requestKey = "changed-page",
            payloadType = "BID_NOTICE_LIST",
            queryType = "CHANGED_AT",
            collectionRunId = runId,
            collectionOperation = "BID_NOTICE_LIST",
            pageNo = 1,
        )

        assertThatThrownBy {
            insertJob(
                requestKey = "registered-page-duplicate",
                payloadType = "BID_NOTICE_LIST",
                queryType = "REGISTERED_AT",
                collectionRunId = runId,
                collectionOperation = "BID_NOTICE_LIST",
                pageNo = 1,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertJobWithPayload(
        requestKey: String,
        requestParams: String,
    ) {
        val jobId = insertJob(requestKey, "BID_NOTICE_LIST")
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_source_payloads (
                processing_job_id,
                source,
                operation,
                collection_mode,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                item_count
            ) VALUES (
                ?,
                'NARA',
                'GET_BID_PBLANC_LIST_INFO_CNSTWK',
                'INCREMENTAL',
                ?,
                CAST(? AS jsonb),
                CAST('{}' AS jsonb),
                ?,
                0
            )
            """.trimIndent(),
            jobId,
            requestKey,
            requestParams,
            OffsetDateTime.parse("2026-07-29T09:00:00+09:00"),
        )
    }

    private fun insertJob(
        requestKey: String,
        payloadType: String,
        queryType: String? = null,
        collectionRunId: Long? = null,
        collectionOperation: String? = null,
        pageNo: Int? = null,
    ): Long {
        val hasQueryType = columnNames("nara_source_payload_processing_jobs").contains("query_type")
        val queryTypeColumn = if (hasQueryType) ", query_type" else ""
        val queryTypeValue = if (hasQueryType) ", ?" else ""
        val args =
            mutableListOf<Any?>(
                payloadType,
                requestKey,
                collectionRunId,
                collectionOperation,
                pageNo,
            )
        if (hasQueryType) args += queryType
        return requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs (
                    payload_type,
                    request_key,
                    collection_run_id,
                    collection_operation,
                    page_no
                    $queryTypeColumn,
                    status,
                    item_count
                ) VALUES (?, ?, ?, ?, ? $queryTypeValue, 'RECEIVED', 0)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                *args.toTypedArray(),
            ),
        )
    }

    private fun insertBidNotice() {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notices (
                bid_ntce_no,
                bid_ntce_ord,
                notice_name,
                bid_type,
                status
            ) VALUES ('MIGRATION-1', '00', '기존 공고', 'CONSTRUCTION', 'NORMAL')
            """.trimIndent(),
        )
    }

    private fun insertCollectionRun(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs (
                    collection_run_key,
                    collection_mode,
                    window_start,
                    window_end,
                    status,
                    started_at
                ) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "query-type-migration-run",
                OffsetDateTime.parse("2026-07-29T09:00:00+09:00"),
                OffsetDateTime.parse("2026-07-29T09:29:59+09:00"),
                OffsetDateTime.parse("2026-07-29T09:00:00+09:00"),
            ),
        )

    private fun columnNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT column_name
            FROM information_schema.columns
            WHERE table_schema = 'public'
              AND table_name = ?
            """.trimIndent(),
            String::class.java,
            tableName,
        )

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
        val postgres: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:16"))
    }
}
