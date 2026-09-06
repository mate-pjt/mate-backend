package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.postgresql.util.PSQLException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.time.OffsetDateTime

class BidDeadlineReminderMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun reset() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(103)
        val postgres = server.container
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
    }

    @Test
    fun migrate_seedBackfillAndLegacyNotifications_preserveExistingRows() {
        jdbc.execute("INSERT INTO accounts(id,email,status) VALUES (1,'migration@example.com','ACTIVE')")
        jdbc.execute(
            "INSERT INTO bid_notices(id,bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,bid_end_date) VALUES (1,'KNOWN','00','기존 공고','CONSTRUCTION','NORMAL','2026-09-05T15:00:00Z'),(2,'NULL','00','미확정','CONSTRUCTION','NORMAL',NULL)",
        )
        // V103__bid_notice_alert_events.sql의 CHECK 목록이다. 현재 enum 확장이 과거 schema fixture에 섞이지 않게 고정한다.
        val oldTypes =
            listOf(
                "COMPANY_MEMBERSHIP_REQUEST_RECEIVED",
                "COMPANY_MEMBERSHIP_REQUEST_APPROVED",
                "COMPANY_MEMBERSHIP_REQUEST_REJECTED",
                "COMPANY_MEMBERSHIP_INVITATION_RECEIVED",
                "COMPANY_MERGE_REQUEST_RECEIVED",
                "COMPANY_MERGE_REJECTED",
                "COMPANY_MERGE_APPEAL_RECEIVED",
                "COMPANY_MERGE_INQUIRY_RECEIVED",
                "COMPANY_MERGE_CLEANUP_STARTED",
                "BID_NOTICE_CORRECTED",
                "BID_NOTICE_REANNOUNCED",
                "BID_NOTICE_RESULT_COMPLETED",
            )
        oldTypes.forEach { type ->
            jdbc.update(
                "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) VALUES (1,?,1,?,CURRENT_TIMESTAMP)",
                type,
                type,
            )
        }
        val before = jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")
        val lower = dbNow()
        migrate()
        val upper = dbNow()
        val seed = jdbc.queryForMap("SELECT * FROM bid_deadline_reminder_rules")
        assertThat(seed["interval_value"]).isEqualTo(3)
        assertThat(seed["interval_unit"]).isEqualTo("DAY")
        assertThat(seed["offset_minutes"]).isEqualTo(4320)
        assertThat(seed["revision"]).isEqualTo(1L)
        val effective = jdbc.queryForObject("SELECT effective_from FROM bid_deadline_reminder_rules", OffsetDateTime::class.java)!!
        assertThat(effective.toInstant()).isBetween(lower.toInstant(), upper.toInstant())
        assertThat(
            jdbc.queryForObject("SELECT deadline_reminder_eligible_from FROM bid_notices WHERE id=1", OffsetDateTime::class.java),
        ).isEqualTo(effective)
        assertThat(
            jdbc.queryForObject("SELECT deadline_reminder_eligible_from FROM bid_notices WHERE id=2", OffsetDateTime::class.java),
        ).isNull()
        assertThat(jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")).isEqualTo(before)
        jdbc.execute("UPDATE bid_deadline_reminder_rules SET deleted_at=updated_at")
        migrate()
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM bid_deadline_reminder_rules WHERE deleted_at IS NULL", Int::class.java),
        ).isZero()
    }

    @Test
    fun rules_invalidIntervalsTimesRevisionAndActors_failNamedChecks() {
        migrate()
        for (change in listOf(
            "interval_value=0",
            "offset_minutes=0",
            "interval_unit='WEEK'",
            "interval_value=2147483647",
            "offset_minutes=1",
        )) {
            rejects("23514", "chk_bdr_rule_interval") { jdbc.execute("UPDATE bid_deadline_reminder_rules SET $change") }
        }
        rejects("23514", "chk_bdr_rule_revision") { jdbc.execute("UPDATE bid_deadline_reminder_rules SET revision=0") }
        for (change in listOf(
            "effective_from=created_at-interval '1 second'",
            "effective_from=updated_at+interval '1 second'",
            "deleted_at=updated_at+interval '1 second'",
        )) {
            rejects("23514", "chk_bdr_rule_times") { jdbc.execute("UPDATE bid_deadline_reminder_rules SET $change") }
        }
        for (change in listOf("created_by_principal=' '", "updated_by_operator_id=0")) {
            rejects("23514", "chk_bdr_rule_actor") { jdbc.execute("UPDATE bid_deadline_reminder_rules SET $change") }
        }
    }

    @Test
    fun deliveries_invalidTimeIntervalAndNotificationIdentity_failNamedConstraints() {
        deliveryFixture()
        for (change in listOf(
            "scheduled_at=scheduled_at+interval '1 microsecond'",
            "delivered_at=scheduled_at-interval '1 microsecond'",
            "delivered_at=deadline_at",
        )) {
            rejects("23514", "chk_bdr_delivery_times") { jdbc.execute("UPDATE bid_deadline_reminder_deliveries SET $change") }
        }
        for (change in listOf("interval_value=0", "interval_unit='WEEK'", "interval_value=2147483647", "rule_revision=0")) {
            rejects("23514", "chk_bdr_delivery_interval") { jdbc.execute("UPDATE bid_deadline_reminder_deliveries SET $change") }
        }
        for (change in listOf("account_id=2", "bid_notice_id=2", "notification_id=2")) {
            rejects("23503", "fk_bdr_delivery_notification") { jdbc.execute("UPDATE bid_deadline_reminder_deliveries SET $change") }
        }
        rejects("23514", "chk_bdr_delivery_type") {
            jdbc.execute("UPDATE bid_deadline_reminder_deliveries SET notification_type='BID_NOTICE_CORRECTED'")
        }
        rejects("23503", "fk_bdr_delivery_rule") { jdbc.execute("UPDATE bid_deadline_reminder_deliveries SET rule_id=9999") }
        rejects(
            "23503",
            "fk_bdr_delivery_notification",
        ) { jdbc.execute("UPDATE account_notifications SET type='BID_NOTICE_CORRECTED' WHERE id=1") }
        rejects("23502", null) { jdbc.execute("UPDATE bid_deadline_reminder_deliveries SET notification_id=NULL") }
        rejects("23505", "pk_bdr_delivery") {
            jdbc.execute("INSERT INTO bid_deadline_reminder_deliveries SELECT * FROM bid_deadline_reminder_deliveries")
        }
        rejects("23505", "uq_bdr_delivery_notification") {
            jdbc.execute(
                "INSERT INTO bid_deadline_reminder_deliveries SELECT account_id,bid_notice_id,deadline_at+interval '1 minute',offset_minutes,rule_id,rule_revision,interval_value,interval_unit,scheduled_at+interval '1 minute',delivered_at,notification_id,notification_type FROM bid_deadline_reminder_deliveries",
            )
        }
    }

    @Test
    fun delivery_ruleDisplayChangeAndSoftDelete_preserveHistoricalSnapshotAndReferences() {
        deliveryFixture()
        val before = jdbc.queryForList("SELECT * FROM bid_deadline_reminder_deliveries")
        jdbc.execute(
            "UPDATE bid_deadline_reminder_rules SET interval_value=72,interval_unit='HOUR',revision=2,updated_at=CURRENT_TIMESTAMP",
        )
        jdbc.execute("UPDATE bid_deadline_reminder_rules SET deleted_at=updated_at")
        assertThat(jdbc.queryForList("SELECT * FROM bid_deadline_reminder_deliveries")).isEqualTo(before)
        rejects("23503", "fk_bdr_delivery_rule") { jdbc.execute("DELETE FROM bid_deadline_reminder_rules") }
        rejects("23503", "fk_bdr_delivery_notification") { jdbc.execute("DELETE FROM account_notifications WHERE id=1") }
    }

    private fun deliveryFixture() {
        migrate()
        jdbc.execute("INSERT INTO accounts(id,email,status) VALUES (1,'first@example.com','ACTIVE'),(2,'second@example.com','ACTIVE')")
        jdbc.execute(
            "INSERT INTO bid_notices(id,bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) VALUES (1,'ONE','00','공고','CONSTRUCTION','NORMAL'),(2,'TWO','00','공고','CONSTRUCTION','NORMAL')",
        )
        jdbc.execute(
            "INSERT INTO account_notifications(id,account_id,type,resource_id,deduplication_key,created_at) VALUES (1,1,'BID_NOTICE_DEADLINE_REMINDER',1,'one',CURRENT_TIMESTAMP),(2,2,'BID_NOTICE_DEADLINE_REMINDER',1,'other-account',CURRENT_TIMESTAMP)",
        )
        jdbc.execute(
            "INSERT INTO bid_deadline_reminder_deliveries(account_id,bid_notice_id,deadline_at,offset_minutes,rule_id,rule_revision,interval_value,interval_unit,scheduled_at,delivered_at,notification_id) SELECT 1,1,CURRENT_TIMESTAMP+interval '10 minutes',4320,id,1,3,'DAY',CURRENT_TIMESTAMP+interval '10 minutes'-interval '3 days',CURRENT_TIMESTAMP,1 FROM bid_deadline_reminder_rules",
        )
    }

    private fun rejects(
        state: String,
        constraint: String?,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action).isInstanceOfSatisfying(RuntimeException::class.java) { failure ->
            val postgres = generateSequence<Throwable>(failure) { it.cause }.filterIsInstance<PSQLException>().first()
            assertThat(postgres.sqlState).isEqualTo(state)
            if (constraint != null) assertThat(postgres.serverErrorMessage?.constraint).isEqualTo(constraint)
        }
    }

    private fun dbNow(): OffsetDateTime = jdbc.queryForObject("SELECT CURRENT_TIMESTAMP", OffsetDateTime::class.java)!!

    private fun migrate() {
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target("104")
            .load()
            .migrate()
    }
}
