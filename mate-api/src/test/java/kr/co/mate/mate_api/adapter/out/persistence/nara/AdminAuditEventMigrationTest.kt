package kr.co.mate.mate_api.adapter.out.persistence.nara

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
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class AdminAuditEventMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate =
            JdbcTemplate(
                DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password),
            )
        SharedPostgresTestServers.migration.resetMigrationDatabase(53)
    }

    @Test
    @DisplayName("V54는 명령별 접수 event와 terminal event를 각각 하나만 허용한다")
    fun migrate_duplicateEvents_rejectsConflictingHistory() {
        val noticeId = insertNotice()
        flyway().migrate()
        val commandId = UUID.randomUUID()

        insertEvent(noticeId, commandId, result = "ACCEPTED")
        insertEvent(noticeId, commandId, result = "COMPLETED")

        assertThatThrownBy { insertEvent(noticeId, commandId, result = "ACCEPTED") }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy { insertEvent(noticeId, commandId, result = "FAILED", errorCode = "REMOTE_FAILURE") }
            .isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM admin_audit_events WHERE command_id = ?",
                Long::class.java,
                commandId,
            ),
        ).isEqualTo(2L)
    }

    @Test
    @DisplayName("V54는 실패 event의 오류 코드와 성공 event의 비어 있는 오류 코드를 강제한다")
    fun migrate_invalidErrorCode_rejectsEvent() {
        val noticeId = insertNotice()
        flyway().migrate()

        assertThatThrownBy { insertEvent(noticeId, UUID.randomUUID(), result = "FAILED") }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy { insertEvent(noticeId, UUID.randomUUID(), result = "ACCEPTED", errorCode = "UNEXPECTED") }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("V54는 허용되지 않은 action·target·result를 거부한다")
    fun migrate_invalidEnumValues_rejectsEvent() {
        val noticeId = insertNotice()
        flyway().migrate()

        assertThatThrownBy { insertEvent(noticeId, UUID.randomUUID(), action = "DELETE_NOTICE") }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy { insertEvent(noticeId, UUID.randomUUID(), targetType = "ACCOUNT") }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy { insertEvent(noticeId, UUID.randomUUID(), result = "RUNNING") }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("V54는 존재하지 않는 공고를 감사 event target으로 저장하지 못하게 한다")
    fun migrate_unknownTarget_rejectsForeignKeyViolation() {
        flyway().migrate()

        assertThatThrownBy { insertEvent(noticeId = Long.MAX_VALUE, commandId = UUID.randomUUID()) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertNotice(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices (
                    bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status
                ) VALUES ('R26BK-AUDIT', '000', '감사 이벤트 계약 테스트', 'GOODS', 'NORMAL')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
            ),
        )

    private fun insertEvent(
        noticeId: Long,
        commandId: UUID,
        action: String = "RECOLLECT_PURCHASE_ITEMS",
        targetType: String = "BID_NOTICE",
        result: String = "ACCEPTED",
        errorCode: String? = null,
    ) {
        val now = OffsetDateTime.now()
        jdbcTemplate.update(
            """
            INSERT INTO admin_audit_events (
                action, command_id, target_type, target_id, actor_principal,
                result, safe_summary, error_code, occurred_at, created_at
            ) VALUES (
                ?, ?, ?, ?, 'test-admin',
                ?, '안전한 감사 요약', ?, ?, ?
            )
            """.trimIndent(),
            action,
            commandId,
            targetType,
            noticeId,
            result,
            errorCode,
            now,
            now,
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
