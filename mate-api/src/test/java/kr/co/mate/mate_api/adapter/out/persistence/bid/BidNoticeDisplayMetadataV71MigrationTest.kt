package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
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
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class BidNoticeDisplayMetadataV71MigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        SharedPostgresTestServers.migration.resetMigrationDatabase(70)
    }

    @Test
    @DisplayName("V71은 현재 source version의 공사 원문만 사용해 공식 메타데이터와 N 규칙을 backfill한다")
    fun v71_matchingConstructionSourceVersion_backfillsOfficialMetadata() {
        val sourceVersion = OffsetDateTime.parse("2026-08-12T14:09:39+09:00")
        val noticeId = insertNotice("CONSTRUCTION", sourceVersion, budgetAmount = 1L)
        val payloadId =
            insertPayload(
                noticeId = noticeId,
                sourceVersionText = "2026-08-12 14:09:39",
                itemFields =
                    """
                    "bdgtAmt":"3000",
                    "asignBdgtAmt":"9999",
                    "presmptPrce":"2700",
                    "VAT":"300",
                    "refNo":" REF-71 ",
                    "prearngPrceDcsnMthdNm":"복수예가",
                    "intrbidYn":"N",
                    "rbidPermsnYn":"Y",
                    "arsltCmptYn":"N",
                    "mtltyAdvcPsblYn":"Y",
                    "rgnDutyJntcontrctYn":"N",
                    "cmmnSpldmdAgrmntClseDt":"2026-08-15 18:30"
                    """.trimIndent(),
            )
        assertThat(payloadId).isPositive()

        flyway().migrate()

        val row =
            jdbcTemplate.queryForMap(
                """
                SELECT budget_amount, estimated_price, vat_amount, reference_number,
                       price_decision_method_name, international_bid, rebid_allowed,
                       performance_competition, manufacturing_restriction_required,
                       mutual_market_entry_allowed, regional_mandatory_joint_contract_rule,
                       joint_supply_agreement_deadline_at
                FROM bid_notices WHERE id = ?
                """.trimIndent(),
                noticeId,
            )
        assertThat(row["budget_amount"]).isEqualTo(3_000L)
        assertThat(row["estimated_price"]).isEqualTo(2_700L)
        assertThat(row["vat_amount"]).isEqualTo(300L)
        assertThat(row["reference_number"]).isEqualTo("REF-71")
        assertThat(row["price_decision_method_name"]).isEqualTo("복수예가")
        assertThat(row["international_bid"]).isEqualTo(false)
        assertThat(row["rebid_allowed"]).isEqualTo(true)
        assertThat(row["performance_competition"]).isEqualTo(false)
        assertThat(row["manufacturing_restriction_required"]).isNull()
        assertThat(row["mutual_market_entry_allowed"]).isEqualTo(true)
        assertThat(row["regional_mandatory_joint_contract_rule"]).isEqualTo("REFER_TO_NOTICE")
        assertThat((row["joint_supply_agreement_deadline_at"] as Timestamp).toInstant())
            .isEqualTo(OffsetDateTime.parse("2026-08-15T18:30:00+09:00").toInstant())
    }

    @Test
    @DisplayName("V71은 현재 공고와 source version이 다른 보존 원문으로 신규 값을 추측하지 않는다")
    fun v71_staleSourceVersion_doesNotBackfillOfficialMetadata() {
        val noticeId =
            insertNotice(
                bidType = "CONSTRUCTION",
                sourceVersion = OffsetDateTime.parse("2026-08-12T14:09:39+09:00"),
                budgetAmount = 777L,
            )
        insertPayload(
            noticeId = noticeId,
            sourceVersionText = "2026-08-12 14:09:38",
            itemFields = """"bdgtAmt":"3000","refNo":"STALE"""",
        )

        flyway().migrate()

        val row = jdbcTemplate.queryForMap("SELECT budget_amount, reference_number FROM bid_notices WHERE id = ?", noticeId)
        assertThat(row["budget_amount"]).isEqualTo(777L)
        assertThat(row["reference_number"]).isNull()
    }

    @Test
    @DisplayName("V71은 같은 현재 source version의 정규화 결과가 다르면 migration을 중단한다")
    fun v71_sameSourceVersionDifferentNormalizedValues_abortsMigration() {
        val sourceVersion = OffsetDateTime.parse("2026-08-12T14:09:39+09:00")
        val noticeId = insertNotice("CONSTRUCTION", sourceVersion, budgetAmount = null)
        insertPayload(noticeId, "2026-08-12 14:09:39", """"bdgtAmt":"3000","refNo":"FIRST"""")
        insertPayload(noticeId, "2026-08-12 14:09:39", """"bdgtAmt":"3000","refNo":"SECOND"""")

        assertThatThrownBy { flyway().migrate() }
            .isInstanceOf(FlywayException::class.java)
            .hasMessageContaining("같은 현재 source version")
    }

    @Test
    @DisplayName("V71 DB 제약은 음수 금액과 업무별 비적용 메타데이터 저장을 거부한다")
    fun v71_constraints_rejectNegativeAndNonApplicableMetadata() {
        val constructionId = insertNotice("CONSTRUCTION", null, budgetAmount = null)
        val goodsId = insertNotice("GOODS", null, budgetAmount = null)
        flyway().migrate()

        assertThatThrownBy {
            jdbcTemplate.update("UPDATE bid_notices SET vat_amount = -1 WHERE id = ?", constructionId)
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update("UPDATE bid_notices SET performance_competition = TRUE WHERE id = ?", goodsId)
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update("UPDATE bid_notices SET manufacturing_restriction_required = TRUE WHERE id = ?", constructionId)
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update("UPDATE bid_notices SET regional_mandatory_joint_contract_rule = 'APPLICABLE' WHERE id = ?", goodsId)
        }.isInstanceOf(DataAccessException::class.java)
    }

    private fun insertNotice(
        bidType: String,
        sourceVersion: OffsetDateTime?,
        budgetAmount: Long?,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices (
                    bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, source_version_at,
                    budget_amount, is_performance_record_required, is_cross_market_allowed
                ) VALUES (?, '00', 'MAT-96 migration test', ?, 'NORMAL', ?, ?, FALSE, FALSE)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "M96-${UUID.randomUUID().toString().take(12)}",
                bidType,
                sourceVersion,
                budgetAmount,
            ),
        )

    private fun insertPayload(
        noticeId: Long,
        sourceVersionText: String,
        itemFields: String,
    ): Long {
        val notice = jdbcTemplate.queryForMap("SELECT bid_ntce_no, bid_ntce_ord, bid_type FROM bid_notices WHERE id = ?", noticeId)
        val runKey = "MAT96-${UUID.randomUUID()}"
        val runId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_collection_runs (
                        collection_run_key, collection_mode, window_start, window_end, status, started_at
                    ) VALUES (?, 'INCREMENTAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RUNNING', CURRENT_TIMESTAMP)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    runKey,
                ),
            )
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, query_type, business_type, status,
                        item_count, succeeded_item_count, collection_run_id, collection_operation, page_no
                    ) VALUES ('BID_NOTICE_LIST', ?, 'REGISTERED_AT', ?, 'PROCESSED', 1, 1, ?, 'BID_NOTICE_LIST', 1)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    runKey,
                    notice["bid_type"],
                    runId,
                ),
            )
        val payloadJson =
            """
            {
              "response": {
                "body": {
                  "items": {
                    "item": [{
                      "bidNtceNo": "${notice["bid_ntce_no"]}",
                      "bidNtceOrd": "${notice["bid_ntce_ord"]}",
                      "chgDt": "$sourceVersionText",
                      $itemFields
                    }]
                  }
                }
              }
            }
            """.trimIndent()
        val payloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_source_payloads (
                        source, operation, collection_mode, request_key, request_params,
                        payload_json, fetched_at, item_count, collection_run_id,
                        collection_operation, processing_job_id
                    ) VALUES ('NARA', 'MAT96', 'INCREMENTAL', ?, '{}'::jsonb, ?::jsonb,
                              CURRENT_TIMESTAMP, 1, ?, 'BID_NOTICE_LIST', ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    runKey,
                    payloadJson,
                    runId,
                    jobId,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_notices (
                collection_run_id, bid_notice_id, bid_ntce_no, bid_ntce_ord, source_payload_id
            ) VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            runId,
            noticeId,
            notice["bid_ntce_no"],
            notice["bid_ntce_ord"],
            payloadId,
        )
        return payloadId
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
