package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.ConfirmAdminNotificationCommand
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** MAT-181이 발급받은 test DB의 synthetic 입력과 원시 결과 관측만 제공한다. */
class AdminNotificationTestFixture(
    val jdbc: JdbcTemplate,
) {
    val now: OffsetDateTime = OffsetDateTime.parse("2026-09-07T08:00:00Z")
    val actor = AdminNotificationActor("internal-api", null)

    fun reset() {
        jdbc.execute("TRUNCATE accounts, companies, admin_notification_templates RESTART IDENTITY CASCADE")
    }

    fun account(
        id: Long,
        status: String = "ACTIVE",
        name: String? = "검증사용자$id",
        deleted: Boolean = false,
    ) {
        jdbc.update(
            "INSERT INTO accounts(id,email,name,status,deleted_at) VALUES (?,?,?,?,?)",
            id,
            "user$id@example.test",
            name,
            status,
            if (deleted) now else null,
        )
    }

    fun accounts(count: Int) {
        for (id in 1..count) account(id.toLong())
    }

    fun company(
        id: Long,
        name: String = "검증회사$id",
        number: String = (1000000000L + id).toString(),
        unverified: Boolean = false,
        deleted: Boolean = false,
    ) {
        jdbc.update(
            "INSERT INTO companies(id,type,company_name,business_number,representative_name,verification_status,deleted_at) VALUES (?,'CLIENT',?,?,'검증대표',?,?)",
            id,
            name,
            number,
            if (unverified) "UNVERIFIED" else "LEGACY",
            if (deleted) now else null,
        )
        jdbc.update("INSERT INTO company_positions(id,company_id,type,name) VALUES (?,?,'CUSTOM','사원')", id, id)
    }

    fun membership(
        account: Long,
        company: Long,
        status: String = "ACTIVE",
    ) {
        jdbc.update(
            "INSERT INTO company_memberships(account_id,company_id,position_id,status,joined_at,ended_at,ended_by_account_id) VALUES (?,?,?,?,?,?,?)",
            account,
            company,
            company,
            status,
            now.minusDays(1),
            if (status ==
                "ACTIVE"
            ) {
                null
            } else {
                now
            },
            if (status == "ACTIVE") null else account,
        )
    }

    fun command(
        target: AdminNotificationTarget = AdminNotificationTarget(AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS),
        key: UUID = UUID.randomUUID(),
    ): ConfirmAdminNotificationCommand =
        ConfirmAdminNotificationCommand(key, target, AdminNotificationContent("검증 제목", "검증 본문", "/notices"), null, actor)

    fun count(table: String): Long = jdbc.queryForObject("SELECT count(*) FROM $table", Long::class.java)!!

    fun recipients(dispatch: Long): List<Long> =
        jdbc.queryForList(
            "SELECT account_id FROM admin_notification_recipients WHERE dispatch_id=? ORDER BY account_id",
            Long::class.java,
            dispatch,
        )

    fun rows(table: String): List<Map<String, Any?>> = jdbc.queryForList("SELECT * FROM $table")
}

@TestConfiguration(proxyBeanMethods = false)
class AdminNotificationTestClockConfiguration {
    @Bean
    @Primary
    fun adminNotificationTestClock(): AdminNotificationTestClock = AdminNotificationTestClock()
}

class AdminNotificationTestClock : Clock() {
    val current = AtomicReference(Instant.parse("2026-09-07T08:00:00Z"))

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)

    override fun instant(): Instant = current.get()
}
