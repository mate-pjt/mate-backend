package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal

@Testcontainers
class BidNoticeConstructionCapabilityLimitMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        SharedPostgresTestServers.migration.resetMigrationDatabase(70)
    }

    @Test
    @DisplayName("V70는 V8과 분리된 sibling table과 current 조회 index만 만든다")
    fun migrate_createsSeparateTableWithoutV8ForeignKey() {
        assertThat(jdbc.queryForObject("SELECT to_regclass('bid_notice_construction_capability_limits')", String::class.java))
            .isEqualTo("bid_notice_construction_capability_limits")
        assertThat(jdbc.queryForObject("SELECT to_regclass('bid_notice_construction_capability_limit_failures')", String::class.java))
            .isNull()
        assertThat(
            jdbc.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE indexname='idx_bn_capability_limits_notice_order'",
                String::class.java,
            ),
        ).contains("bid_notice_id", "group_no", "sequence_no", "WHERE (deleted_at IS NULL)")
        assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*)
                FROM pg_constraint constraint_row
                JOIN pg_class target ON target.oid = constraint_row.confrelid
                WHERE constraint_row.conrelid = 'bid_notice_construction_capability_limits'::regclass
                  AND target.relname LIKE 'bid_notice_license_limit%'
                """.trimIndent(),
                Int::class.java,
            ),
        ).isZero()
    }

    @Test
    @DisplayName("current와 official successor와 unmapped provenance shape은 유효하다")
    fun constraints_acceptValidMappingShapes() {
        val fixture = fixture()

        insertLimit(fixture, groupNo = 1, sequenceNo = 1, status = "CURRENT_CODE", industryId = fixture.currentIndustryId)
        insertLimit(
            fixture,
            groupNo = 1,
            sequenceNo = 2,
            status = "OFFICIAL_SUCCESSOR",
            industryId = fixture.successorIndustryId,
            mappingId = fixture.successorMappingId,
        )
        insertLimit(fixture, groupNo = 2, sequenceNo = 1, status = "UNMAPPED")

        assertThat(
            jdbc
                .queryForList(
                    """
                    SELECT group_no, sequence_no, mapping_status
                    FROM bid_notice_construction_capability_limits
                    ORDER BY group_no, sequence_no
                    """.trimIndent(),
                ).map { Triple(it["group_no"], it["sequence_no"], it["mapping_status"]) },
        ).containsExactly(
            Triple(1, 1, "CURRENT_CODE"),
            Triple(1, 2, "OFFICIAL_SUCCESSOR"),
            Triple(2, 1, "UNMAPPED"),
        )
    }

    @Test
    @DisplayName("V70는 mapping shape와 target provenance와 active position을 각각 강제한다")
    fun constraints_rejectInvalidShapesAndDuplicateCurrentPosition() {
        val fixture = fixture()
        val wrongMappingTargetIndustryId = industryId("4991")

        assertThatThrownBy {
            insertLimit(
                fixture,
                groupNo = 1,
                sequenceNo = 1,
                status = "CURRENT_CODE",
                industryId = fixture.currentIndustryId,
                mappingId = fixture.successorMappingId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            insertLimit(
                fixture,
                groupNo = 1,
                sequenceNo = 1,
                status = "OFFICIAL_SUCCESSOR",
                industryId = wrongMappingTargetIndustryId,
                mappingId = fixture.successorMappingId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        insertLimit(fixture, groupNo = 1, sequenceNo = 1, status = "CURRENT_NAME", industryId = fixture.currentIndustryId)
        val secondPayloadId = insertSourcePayload("second")
        assertThatThrownBy {
            insertLimit(
                fixture.copy(sourcePayloadId = secondPayloadId),
                groupNo = 1,
                sequenceNo = 1,
                status = "CURRENT_NAME",
                industryId = fixture.currentIndustryId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            insertLimit(fixture, groupNo = 2, sequenceNo = 1, status = "UNMAPPED", amount = BigDecimal("-1"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun fixture(): Fixture {
        val sourcePayloadId = insertSourcePayload("fixture")
        val bidNoticeId =
            required(
                jdbc.queryForObject(
                    "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) VALUES ('MAT77-V70','00','migration fixture','CONSTRUCTION','NORMAL') RETURNING id",
                    Long::class.java,
                ),
            )
        val currentIndustryId = industryId("4989")
        val successorMappingId =
            required(
                jdbc.queryForObject(
                    """
                    SELECT id
                    FROM industry_reference_mappings
                    WHERE source_system='COMMON'
                      AND normalized_source_name='토공사업'
                      AND mapping_kind='OFFICIAL_SUCCESSOR'
                      AND is_active=TRUE
                      AND deleted_at IS NULL
                    """.trimIndent(),
                    Long::class.java,
                ),
            )
        val successorIndustryId =
            required(
                jdbc.queryForObject(
                    "SELECT target_industry_id FROM industry_reference_mappings WHERE id=?",
                    Long::class.java,
                    successorMappingId,
                ),
            )
        return Fixture(sourcePayloadId, bidNoticeId, currentIndustryId, successorIndustryId, successorMappingId)
    }

    private fun insertSourcePayload(suffix: String): Long =
        required(
            jdbc.queryForObject(
                """
                WITH input(request_key) AS (VALUES (?)),
                inserted_job AS (
                    INSERT INTO nara_source_payload_processing_jobs(
                        payload_type,request_key,status,item_count,business_type,query_type
                    )
                    SELECT 'BID_NOTICE_LIST', request_key, 'RECEIVED', 1, 'CONSTRUCTION', 'REGISTERED_AT' FROM input
                    RETURNING id
                )
                INSERT INTO bid_notice_source_payloads(
                    source,operation,collection_mode,request_key,request_params,payload_json,fetched_at,item_count,processing_job_id
                )
                SELECT 'NARA','GET_BID_PBLANC_LIST_INFO_CNSTWK','AUTO',input.request_key,
                       '{}'::jsonb,'{}'::jsonb,CURRENT_TIMESTAMP,1,inserted_job.id
                FROM input CROSS JOIN inserted_job
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "v70-$suffix",
            ),
        )

    private fun industryId(code: String): Long =
        required(jdbc.queryForObject("SELECT id FROM industries WHERE code=?", Long::class.java, code))

    private fun insertLimit(
        fixture: Fixture,
        groupNo: Int,
        sequenceNo: Int,
        status: String,
        industryId: Long? = null,
        mappingId: Long? = null,
        amount: BigDecimal = BigDecimal("100"),
    ) {
        val current = status == "CURRENT_CODE" || status == "CURRENT_NAME"
        val rawName = if (current) "지반조성ㆍ포장공사업" else "토공사업"
        val rawCode = if (current) "4989" else "0045"
        jdbc.update(
            """
            INSERT INTO bid_notice_construction_capability_limits(
                source_payload_id,bid_notice_id,source_notice_item_index,group_no,sequence_no,
                raw_entry,raw_industry_name,raw_industry_code,required_amount_krw,
                mapping_status,matched_industry_id,industry_reference_mapping_id
            ) VALUES (?,?,0,?,?, ?,?,?,?, ?,?,?)
            """.trimIndent(),
            fixture.sourcePayloadId,
            fixture.bidNoticeId,
            groupNo,
            sequenceNo,
            "[1^$rawName^$rawCode^$amount]",
            rawName,
            rawCode,
            amount,
            status,
            industryId,
            mappingId,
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

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private data class Fixture(
        val sourcePayloadId: Long,
        val bidNoticeId: Long,
        val currentIndustryId: Long,
        val successorIndustryId: Long,
        val successorMappingId: Long,
    )

    private companion object {
        private const val MIGRATION_LOCATION = "classpath:db/migration"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}
