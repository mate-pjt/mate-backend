package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationClaim
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecoveryPort
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationRetryPolicy
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.OffsetDateTime

/** 발송→수신자 잠금 아래 만료/실패 처리권만 회수한다. 늦은 실패가 완료나 새 처리권을 되돌리지 못한다. */
@Repository
class AdminNotificationRecoveryAdapter(
    private val sql: AdminNotificationSqlExecutor,
    private val states: AdminNotificationDispatchStateWriter,
    private val clock: Clock,
) : AdminNotificationRecoveryPort {
    override fun expire(
        dispatchId: Long,
        size: Int,
        budget: AdminNotificationDbBudget,
    ): Long {
        if (!states.lock(dispatchId, true, budget)) return 0
        val now = OffsetDateTime.now(clock)
        val rows =
            sql.fetch(
                budget,
                """
                SELECT account_id, attempt_count FROM admin_notification_recipients
                WHERE dispatch_id = ? AND status = 'PROCESSING' AND lease_expires_at <= ?::timestamptz
                ORDER BY lease_expires_at, account_id LIMIT ? FOR UPDATE SKIP LOCKED
                """.trimIndent(),
                dispatchId,
                now,
                size,
            )
        return recover(dispatchId, rows, now, "LEASE_EXPIRED", budget)
    }

    override fun fail(
        claim: AdminNotificationClaim,
        budget: AdminNotificationDbBudget,
    ): Long {
        if (claim.accountIds.isEmpty() || !states.lock(claim.dispatchId, false, budget)) return 0
        val now = OffsetDateTime.now(clock)
        // B가 이미 commit됐거나 다른 처리권이 생겼다면 이 조건에 맞지 않아 읽음/완료/새 token을 보존한다.
        val marks = claim.accountIds.joinToString(",") { "?" }
        val rows =
            sql.fetch(
                budget,
                """
                SELECT account_id, attempt_count FROM admin_notification_recipients
                WHERE dispatch_id = ? AND status = 'PROCESSING' AND claim_token = ?::uuid AND lease_expires_at > ?::timestamptz
                    AND account_id IN ($marks)
                ORDER BY account_id FOR UPDATE
                """.trimIndent(),
                claim.dispatchId,
                claim.token,
                now,
                *claim.accountIds.toTypedArray(),
            )
        return recover(claim.dispatchId, rows, now, "DELIVERY_FAILED", budget)
    }

    /** 잠근 최대 200행의 시도에 도메인 지연을 적용한다. null 지연은 최종 실패이며 실제 전이 수만 집계한다. */
    private fun recover(
        dispatchId: Long,
        rows: List<Record>,
        now: OffsetDateTime,
        code: String,
        budget: AdminNotificationDbBudget,
    ): Long {
        if (rows.isEmpty()) return 0
        val values = rows.joinToString(",") { "(?::bigint, ?::text, ?::timestamptz)" }
        val bindings = mutableListOf<Any?>()
        rows.forEach { row ->
            val delay = AdminNotificationRetryPolicy.delayAfterFailure(requireNotNull(row.get("attempt_count", Int::class.java)))
            bindings.add(requireNotNull(row.get("account_id", Long::class.java)))
            bindings.add(if (delay == null) "FAILED" else "RETRY_WAIT")
            bindings.add(delay?.let(now::plus))
        }
        bindings.addAll(listOf(code, now, dispatchId))
        // 선행 발송/수신자 잠금이 유지된 같은 거래다. 선택한 행 외에는 상태를 바꾸지 않는다.
        val changed =
            sql
                .fetch(
                    budget,
                    """
                    WITH changes(account_id, next_status, next_at) AS (VALUES $values), updated AS (
                        UPDATE admin_notification_recipients r SET status = c.next_status, next_attempt_at = c.next_at,
                            claim_token = NULL, lease_expires_at = NULL, failure_code = ?, updated_at = ?::timestamptz
                        FROM changes c WHERE r.dispatch_id = ? AND r.account_id = c.account_id AND r.status = 'PROCESSING'
                        RETURNING r.status
                    )
                    SELECT count(*) AS total, count(*) FILTER (WHERE status = 'FAILED') AS failed FROM updated
                    """.trimIndent(),
                    *bindings.toTypedArray(),
                ).single()
        val total = requireNotNull(changed.get("total", Long::class.java))
        check(total == rows.size.toLong()) { "잠근 처리권의 회수 수가 일치하지 않습니다." }
        states.refresh(dispatchId, 0, requireNotNull(changed.get("failed", Long::class.java)), OffsetDateTime.now(clock), budget)
        return total
    }
}
