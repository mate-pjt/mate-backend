package kr.co.mate.mate_api.adapter.out.persistence.nara

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.OffsetDateTime

@Testcontainers
class BidNoticeBaseAmountContractMigrationTest {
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
        SharedPostgresTestServers.migration.resetMigrationDatabase(20)
    }

    @DisplayName("V21~V25는 기존 활성 공고의 상태를 만들고 구식 금액 컬럼을 제거한다")
    @Test
    fun migrate_activeNoticeWithoutLegacyAmount_createsStatesAndRemovesLegacyColumns() {
        val createdAt = OffsetDateTime.parse("2026-07-25T10:00:00+09:00")
        val bidNoticeId = insertBidNotice("R26BK000001", createdAt = createdAt)

        migrateTo(25)

        val baseAmount =
            jdbcTemplate.queryForMap(
                """
                SELECT publication_status, last_checked_at, next_check_at, base_amount
                FROM bid_notice_base_amounts
                WHERE bid_notice_id = ?
                """.trimIndent(),
                bidNoticeId,
            )
        assertThat(baseAmount["publication_status"]).isEqualTo("UNCHECKED")
        assertThat(baseAmount["last_checked_at"]).isNull()
        assertThat((baseAmount["next_check_at"] as java.sql.Timestamp).toInstant()).isEqualTo(createdAt.toInstant())
        assertThat(baseAmount["base_amount"]).isNull()

        val aValue =
            jdbcTemplate.queryForMap(
                """
                SELECT acquisition_status, calculation_status, last_checked_at, next_check_at
                FROM bid_notice_a_values
                WHERE bid_notice_id = ?
                """.trimIndent(),
                bidNoticeId,
            )
        assertThat(aValue["acquisition_status"]).isEqualTo("WAITING_BASE_AMOUNT")
        assertThat(aValue["calculation_status"]).isEqualTo("NOT_REQUESTED")
        assertThat(aValue["last_checked_at"]).isNull()
        assertThat(aValue["next_check_at"]).isNull()

        assertThat(columnNames("bid_notices"))
            .doesNotContain("base_price", "pure_construction_cost", "has_a_value")
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM bid_notice_a_value_component_definitions
                WHERE review_status = 'APPROVED'
                  AND official_source = '조달청 공식 명세'
                """.trimIndent(),
                Int::class.java,
            ),
        ).isEqualTo(8)
        assertThat(insertBaseAmountJob()).isPositive()
    }

    @DisplayName("V25는 구식 기초금액이 신규 상태로 안전하게 이전되지 않았으면 컬럼 제거를 중단한다")
    @Test
    fun migrate_legacyBaseAmountMismatch_failsBeforeDroppingColumns() {
        insertBidNotice(
            bidNtceNo = "R26BK000002",
            createdAt = OffsetDateTime.parse("2026-07-25T10:00:00+09:00"),
            basePrice = 1_000_000L,
        )

        assertThatThrownBy { migrateTo(25) }
            .isInstanceOf(FlywayException::class.java)
            .hasMessageContaining("구식 기초금액과 신규 기초금액이 일치하지 않습니다")
    }

    @DisplayName("V25는 삭제된 공고라도 신규 상태가 없으면 조용히 구식 컬럼을 제거하지 않는다")
    @Test
    fun migrate_deletedNoticeWithoutNormalizedStates_failsBeforeDroppingColumns() {
        insertBidNotice(
            bidNtceNo = "R26BK000003",
            createdAt = OffsetDateTime.parse("2026-07-25T10:00:00+09:00"),
            deletedAt = OffsetDateTime.parse("2026-07-26T10:00:00+09:00"),
        )

        assertThatThrownBy { migrateTo(25) }
            .isInstanceOf(FlywayException::class.java)
            .hasMessageContaining("기초금액 상태가 연결되지 않은 공고가 존재합니다")
    }

    @DisplayName("V72는 기존 공사 공식 값과 출처를 NOTICE로 보존하고 물품 A 상태를 보정한다")
    @Test
    fun migrate_publishedConstructionValue_preservesOfficialValueAndCorrectsGoodsAState() {
        migrateTo(71)
        val sourceInputAt = OffsetDateTime.parse("2026-08-01T09:30:00+09:00")
        val createdAt = OffsetDateTime.parse("2026-08-01T10:00:00+09:00")
        val updatedAt = createdAt.plusMinutes(5)
        val constructionNoticeId = insertCurrentBidNotice("R26BK-V72-C", "CONSTRUCTION", createdAt)
        val goodsNoticeId = insertCurrentBidNotice("R26BK-V72-G", "GOODS", createdAt)
        val sourcePayloadId = insertCurrentBaseAmountPayload(constructionNoticeId, createdAt)
        val collectionStateId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_base_amounts (
                        bid_notice_id, publication_status, base_amount, evaluation_base_amount,
                        pure_construction_cost, available_amount, source_input_at,
                        reserve_price_range_begin_rate, reserve_price_range_end_rate,
                        last_source_payload_id, last_checked_at, created_at, updated_at
                    ) VALUES (?, 'PUBLISHED', 1000000, 990000, 800000, 950000, ?, 97.0, 103.0, ?, ?, ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    constructionNoticeId,
                    sourceInputAt,
                    sourcePayloadId,
                    updatedAt,
                    createdAt,
                    updatedAt,
                ),
            )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amounts (bid_notice_id, publication_status, created_at, updated_at) VALUES (?, 'UNCHECKED', ?, ?)",
            goodsNoticeId,
            createdAt,
            createdAt,
        )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_a_values (bid_notice_id, acquisition_status, calculation_status) VALUES (?, 'WAITING_BASE_AMOUNT', 'NOT_REQUESTED')",
            constructionNoticeId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_a_values (
                bid_notice_id, acquisition_status, calculation_status, next_check_at,
                recheck_ended_at, recheck_end_reason
            ) VALUES (?, 'WAITING_BASE_AMOUNT', 'NOT_REQUESTED', ?, ?, 'legacy')
            """.trimIndent(),
            goodsNoticeId,
            updatedAt,
            updatedAt,
        )

        migrateTo(72)

        val state =
            jdbcTemplate.queryForMap(
                "SELECT * FROM bid_notice_base_amount_collection_states WHERE bid_notice_id = ?",
                constructionNoticeId,
            )
        assertThat(state["id"]).isEqualTo(collectionStateId)
        assertThat(state["publication_status"]).isEqualTo("PUBLISHED")
        assertThat((state["last_checked_at"] as java.sql.Timestamp).toInstant()).isEqualTo(updatedAt.toInstant())
        assertThat(state["last_complete_snapshot_at"]).isNull()
        assertThat(state["last_complete_source_payload_id"]).isNull()
        assertThat(columnNames("bid_notice_base_amount_collection_states"))
            .doesNotContain("base_amount", "source_input_at", "last_source_payload_id")

        val officialValue =
            jdbcTemplate.queryForMap(
                "SELECT * FROM bid_notice_base_amounts WHERE bid_notice_id = ? AND scope = 'NOTICE'",
                constructionNoticeId,
            )
        assertThat(officialValue["bid_classification_no"]).isNull()
        assertThat(officialValue["base_amount"]).isEqualTo(1_000_000L)
        assertThat(officialValue["evaluation_base_amount"]).isEqualTo(990_000L)
        assertThat(officialValue["pure_construction_cost"]).isEqualTo(800_000L)
        assertThat(officialValue["available_amount"]).isEqualTo(950_000L)
        assertThat((officialValue["source_input_at"] as java.sql.Timestamp).toInstant()).isEqualTo(sourceInputAt.toInstant())
        assertThat(officialValue["source_payload_id"]).isEqualTo(sourcePayloadId)
        assertThat((officialValue["created_at"] as java.sql.Timestamp).toInstant()).isEqualTo(createdAt.toInstant())
        assertThat((officialValue["updated_at"] as java.sql.Timestamp).toInstant()).isEqualTo(updatedAt.toInstant())

        val goodsAState =
            jdbcTemplate.queryForMap(
                "SELECT acquisition_status, is_applicable, next_check_at, recheck_ended_at, recheck_end_reason FROM bid_notice_a_values WHERE bid_notice_id = ?",
                goodsNoticeId,
            )
        assertThat(goodsAState["acquisition_status"]).isEqualTo("NOT_APPLICABLE")
        assertThat(goodsAState["is_applicable"]).isEqualTo(false)
        assertThat(goodsAState["next_check_at"]).isNull()
        assertThat(goodsAState["recheck_ended_at"]).isNull()
        assertThat(goodsAState["recheck_end_reason"]).isNull()

        assertThat(constraintNames("bid_notice_base_amount_collection_states"))
            .contains(
                "uq_bn_base_amount_collection_state_notice",
                "fk_bn_base_amount_collection_state_notice",
                "fk_bn_base_amount_collection_state_complete_payload",
                "chk_bn_base_amount_collection_state_complete_snapshot",
            ).doesNotContain(
                "uq_bid_notice_base_amount_notice",
                "fk_bid_notice_base_amount_notice",
                "fk_bid_notice_base_amount_last_payload",
            )
        assertThat(indexNames("bid_notice_base_amount_collection_states"))
            .contains("idx_bn_base_amount_collection_state_recheck")
            .doesNotContain("idx_bid_notice_base_amount_recheck")

        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE bid_notice_base_amount_collection_states SET last_complete_snapshot_at = ? WHERE bid_notice_id = ?",
                updatedAt,
                constructionNoticeId,
            )
        }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_base_amounts (
                    bid_notice_id, scope, bid_classification_no, base_amount,
                    source_input_at, source_payload_id
                ) VALUES (?, 'CLASSIFICATION', '0', 1, ?, ?)
                """.trimIndent(),
                constructionNoticeId,
                sourceInputAt,
                sourcePayloadId,
            )
        }.isInstanceOf(RuntimeException::class.java)
    }

    @DisplayName("V73은 기초금액 원문이 BASE_AMOUNT가 아닌 Job에 연결된 V72 데이터에서 중단한다")
    @Test
    fun migrate_baseAmountPayloadLinkedToWrongJobPayloadType_fails() {
        migrateTo(72)
        val createdAt = OffsetDateTime.parse("2026-08-18T10:00:00+09:00")
        val noticeId = insertCurrentBidNotice("R26BK-V73-WRONG-JOB", "CONSTRUCTION", createdAt)
        val payloadId = insertCurrentBaseAmountPayload(noticeId, createdAt)
        jdbcTemplate.update(
            """
            UPDATE nara_source_payload_processing_jobs
               SET payload_type = 'BID_RESULT',
                   collection_operation = 'BID_RESULT'
             WHERE id = (
                 SELECT processing_job_id
                   FROM bid_notice_base_amount_source_payloads
                  WHERE id = ?
             )
            """.trimIndent(),
            payloadId,
        )

        assertThatThrownBy { flyway().migrate() }
            .isInstanceOf(FlywayException::class.java)
            .hasMessageContaining("기초금액 원문과 연결된 Job의 유형 또는 업무 유형이 올바르지 않습니다")
    }

    @Test
    @DisplayName("V134는 분류 0과 양의 번호를 허용하고 잘못된 identity를 거부한다")
    fun migrate_v134_acceptsCanonicalZeroAndPositiveOnly() {
        migrateTo(133)
        val at = OffsetDateTime.parse("2026-08-18T10:00:00+09:00")
        val noticeId = insertCurrentBidNotice("R26BK-V134", "GOODS", at)
        val payloadId = insertCurrentBaseAmountPayload(noticeId, at, currentSchema = true)
        migrateTo(134)

        fun insert(
            scope: String,
            number: String?,
        ) = jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amounts
            (bid_notice_id, scope, bid_classification_no, base_amount, source_input_at, source_payload_id)
            VALUES (?, ?, ?, 1, ?, ?)
            """.trimIndent(),
            noticeId,
            scope,
            number,
            at,
            payloadId,
        )
        insert("NOTICE", null)
        insert("CLASSIFICATION", "0")
        insert("CLASSIFICATION", "1")
        listOf(null, "00", "01", "-1").forEach { invalid ->
            assertThatThrownBy { insert("CLASSIFICATION", invalid) }.isInstanceOf(RuntimeException::class.java)
        }
        assertThatThrownBy { insert("NOTICE", "0") }.isInstanceOf(RuntimeException::class.java)
    }

    private fun insertCurrentBidNotice(
        bidNtceNo: String,
        bidType: String,
        createdAt: OffsetDateTime,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices (
                    bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, created_at, updated_at
                ) VALUES (?, '000', '마이그레이션 테스트 공고', ?, 'NORMAL', ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                bidNtceNo,
                bidType,
                createdAt,
                createdAt,
            ),
        )

    private fun insertCurrentBaseAmountPayload(
        bidNoticeId: Long,
        fetchedAt: OffsetDateTime,
        currentSchema: Boolean = false,
    ): Long {
        val requestKey = "base-amount:v72:migration"
        val runId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_collection_runs (
                        collection_run_key, collection_mode, window_start, window_end, status, started_at
                    ) VALUES (?, 'MANUAL_REPAIR', ?, ?, 'RUNNING', ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestKey,
                    fetchedAt,
                    fetchedAt,
                    fetchedAt,
                ),
            )
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, 'BASE_AMOUNT', 'PENDING')",
            runId,
        )
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, collection_run_id, collection_operation,
                        status, item_count, succeeded_item_count, failed_item_count, excluded_item_count
                        ${if (currentSchema) ", business_type" else ""}
                    ) VALUES ('BASE_AMOUNT', ?, ?, 'BASE_AMOUNT', 'PROCESSED', 1, 1, 0, 0
                        ${if (currentSchema) ", 'GOODS'" else ""})
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestKey,
                    runId,
                ),
            )
        return requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_base_amount_source_payloads (
                    processing_job_id, collection_run_id, collection_operation, source_operation,
                    request_scope, request_key, request_params, target_bid_notice_id,
                    requested_bid_ntce_no, requested_bid_ntce_ord, item_count, payload_json, fetched_at
                    ${if (currentSchema) ", business_type" else ""}
                ) SELECT ?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', 'BID_NOTICE', ?, '{}'::jsonb, id,
                         bid_ntce_no, bid_ntce_ord, 1, '{}'::jsonb, ?
                         ${if (currentSchema) ", 'GOODS'" else ""}
                  FROM bid_notices
                 WHERE id = ?
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                runId,
                requestKey,
                fetchedAt,
                bidNoticeId,
            ),
        )
    }

    private fun insertBidNotice(
        bidNtceNo: String,
        createdAt: OffsetDateTime,
        basePrice: Long? = null,
        deletedAt: OffsetDateTime? = null,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notices (
                bid_ntce_no,
                bid_ntce_ord,
                notice_name,
                bid_type,
                status,
                base_price,
                created_at,
                updated_at,
                deleted_at
            ) VALUES (?, '000', '마이그레이션 테스트 공고', 'CONSTRUCTION', 'NORMAL', ?, ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            bidNtceNo,
            basePrice,
            createdAt,
            createdAt,
            deletedAt,
        ) ?: error("마이그레이션 테스트 공고를 저장할 수 없습니다.")

    private fun insertBaseAmountJob(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                payload_type,
                request_key,
                status
            ) VALUES ('BASE_AMOUNT', 'base-amount:migration:test', 'RECEIVED')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
        ) ?: error("BASE_AMOUNT 공통 Job을 저장할 수 없습니다.")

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

    private fun constraintNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT constraint_name
            FROM information_schema.table_constraints
            WHERE table_schema = 'public'
              AND table_name = ?
            """.trimIndent(),
            String::class.java,
            tableName,
        )

    private fun indexNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT indexname
            FROM pg_indexes
            WHERE schemaname = 'public'
              AND tablename = ?
            """.trimIndent(),
            String::class.java,
            tableName,
        )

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
