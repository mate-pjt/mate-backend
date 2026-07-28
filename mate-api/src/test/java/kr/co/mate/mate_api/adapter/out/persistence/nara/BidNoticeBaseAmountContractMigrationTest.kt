package kr.co.mate.mate_api.adapter.out.persistence.nara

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
import org.testcontainers.utility.DockerImageName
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
        flyway().clean()
        migrateTo(20)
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
        val postgres: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse("postgres:16"))
    }
}
