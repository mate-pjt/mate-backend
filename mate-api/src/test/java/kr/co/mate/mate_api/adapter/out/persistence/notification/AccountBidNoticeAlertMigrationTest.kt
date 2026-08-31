package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.OffsetDateTime

/** V100의 공고 알림 이력과 기존 계정 알림 확장 불변식을 검증한다. */
@Testcontainers
class AccountBidNoticeAlertMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(99)
        val postgres = server.container
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
    }

    @Test
    fun `V100 backfills the legacy notification key and allows distinct event keys`() {
        val accountId = insertAccount()
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,created_at) VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',10,?)",
            accountId,
            NOW,
        )

        migrateToV100()

        assertThat(
            jdbc.queryForObject(
                "SELECT deduplication_key FROM account_notifications WHERE account_id=?",
                String::class.java,
                accountId,
            ),
        ).isEqualTo("COMPANY_MEMBERSHIP_REQUEST_RECEIVED:10")
        assertThat(
            jdbc.update(
                "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at,title_snapshot,body_snapshot,action_path_snapshot) VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',10,'request:10:reminded',?,'제목','본문','/requests/10')",
                accountId,
                NOW.plusSeconds(1),
            ),
        ).isEqualTo(1)
        assertThatThrownBy {
            jdbc.update(
                "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_APPROVED',11,'request:10:reminded',?)",
                accountId,
                NOW.plusSeconds(2),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        listOf(
            "/",
            "/requests/10",
            "/requests/10?tab=history#latest",
            "/notices/%EA%B3%B5%EA%B3%A0",
        ).forEach { path ->
            assertThat(
                jdbc.update("UPDATE account_notifications SET action_path_snapshot=? WHERE account_id=?", path, accountId),
            ).describedAs("normal internal path must be accepted: %s", path)
                .isEqualTo(2)
        }
        listOf(
            "https://outside.example",
            "//outside.example/path",
            "/redirect/https://outside.example",
            "/requests/10 next",
            "/requests/10\tnext",
            "/requests/10\u0001next",
            "/%2Foutside.example/path",
            "/%2foutside.example/path",
            "/%5Coutside.example/path",
            "/%5coutside.example/path",
            "/%252Foutside.example/path",
            "/%252foutside.example/path",
            "/%255Coutside.example/path",
            "/%255coutside.example/path",
            "/%25252Foutside.example/path",
            "/%25255coutside.example/path",
        ).forEach { path ->
            assertThatThrownBy {
                jdbc.update("UPDATE account_notifications SET action_path_snapshot=? WHERE account_id=?", path, accountId)
            }.describedAs("external-path bypass must be rejected: %s", path)
                .isInstanceOf(DataIntegrityViolationException::class.java)
        }
    }

    @Test
    fun `V100 rejects a backslash path that a browser can normalize to an external host`() {
        val accountId = insertAccount()
        migrateToV100()
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',10,'backslash-bypass',?)",
            accountId,
            NOW,
        )

        assertThatThrownBy {
            jdbc.update("UPDATE account_notifications SET action_path_snapshot=? WHERE account_id=?", "/\\outside.example/path", accountId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `V100 bounds every delivery snapshot`() {
        val accountId = insertAccount()
        migrateToV100()
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',10,'snapshot-limit',?)",
            accountId,
            NOW,
        )

        listOf(
            "title_snapshot" to "가".repeat(301),
            "body_snapshot" to "나".repeat(5001),
            "action_path_snapshot" to "/" + "a".repeat(1000),
        ).forEach { (column, value) ->
            assertThatThrownBy {
                jdbc.update("UPDATE account_notifications SET $column=? WHERE account_id=?", value, accountId)
            }.isInstanceOf(DataIntegrityViolationException::class.java)
        }
    }

    @Test
    fun `V100 keeps one alert row and enforces the disable time boundary`() {
        migrateToV100()
        val accountId = insertAccount()
        val bidNoticeId = insertBidNotice()

        jdbc.update(
            "INSERT INTO account_bid_notice_alerts(account_id,bid_notice_id,registered_at,created_at,updated_at) VALUES (?,?,?,?,?)",
            accountId,
            bidNoticeId,
            NOW,
            NOW,
            NOW,
        )

        assertThatThrownBy {
            jdbc.update(
                "INSERT INTO account_bid_notice_alerts(account_id,bid_notice_id,registered_at,created_at,updated_at) VALUES (?,?,?,?,?)",
                accountId,
                bidNoticeId,
                NOW,
                NOW,
                NOW,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE account_bid_notice_alerts SET disabled_at=?, updated_at=? WHERE account_id=? AND bid_notice_id=?",
                NOW.minusSeconds(1),
                NOW.plusSeconds(1),
                accountId,
                bidNoticeId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES ('mat175@example.com','ACTIVE') RETURNING id",
                Long::class.java,
            ),
        )

    private fun insertBidNotice(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) VALUES ('MAT175','00','알림 공고','CONSTRUCTION','NORMAL') RETURNING id",
                Long::class.java,
            ),
        )

    private fun migrateToV100() {
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("100"))
            .load()
            .migrate()
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-31T10:00:00+09:00")
    }
}
