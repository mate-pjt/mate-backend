package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import org.springframework.jdbc.core.JdbcTemplate
import java.time.OffsetDateTime

/** MAT-176의 격리 PostgreSQL에서만 쓰는 공고·등록 fixture다. */
class ReminderTestData(
    val jdbc: JdbcTemplate,
) {
    val now: OffsetDateTime = OffsetDateTime.parse("2026-09-05T12:00:00Z")

    fun reset() {
        jdbc.execute("TRUNCATE accounts, bid_notices, bid_deadline_reminder_rules RESTART IDENTITY CASCADE")
    }

    fun rule(
        minutes: Int,
        effective: OffsetDateTime = now.minusDays(2),
    ): Long =
        jdbc.queryForObject(
            "INSERT INTO bid_deadline_reminder_rules(interval_value,interval_unit,offset_minutes,effective_from,created_at,updated_at,created_by_principal,updated_by_principal) VALUES (?,'MINUTE',?,?,?,?,'independent','independent') RETURNING id",
            Long::class.java,
            minutes,
            minutes,
            effective,
            effective,
            effective,
        )!!

    fun notice(
        number: Int = 1,
        deadline: OffsetDateTime = now.plusMinutes(10),
        basis: OffsetDateTime = now.minusDays(2),
    ): Long {
        val id =
            jdbc.queryForObject(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,bid_end_date,deadline_reminder_eligible_from) VALUES (?,'00','독립 검증 공고','CONSTRUCTION','NORMAL',?,?) RETURNING id",
                Long::class.java,
                "INDEPENDENT-$number",
                deadline,
                basis,
            )!!
        jdbc.update("INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?)", id, now.minusDays(2))
        return id
    }

    fun accounts(size: Int) {
        jdbc.update(
            "INSERT INTO accounts(id,email,status) SELECT n,'independent-'||n||'@example.com','ACTIVE' FROM generate_series(1,?) n",
            size,
        )
    }

    fun follow(
        account: Long,
        notice: Long,
        registered: OffsetDateTime = now.minusDays(2),
    ) {
        jdbc.update(
            "INSERT INTO account_bid_notice_alerts(account_id,bid_notice_id,registered_at,created_at,updated_at) VALUES (?,?,?,?,?)",
            account,
            notice,
            registered,
            registered,
            now,
        )
    }

    fun count(table: String): Int = jdbc.queryForObject("SELECT count(*) FROM $table", Int::class.java)!!
}
