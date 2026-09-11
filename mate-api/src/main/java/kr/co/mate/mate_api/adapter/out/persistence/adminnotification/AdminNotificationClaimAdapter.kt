package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationClaim
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationClaimPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** worker만 SKIP LOCKED로 경쟁을 건너뛰고 확정된 계정 ID에 유한 처리권을 저장한다. */
@Repository
class AdminNotificationClaimAdapter(
    private val sql: AdminNotificationSqlExecutor,
    private val states: AdminNotificationDispatchStateWriter,
    private val clock: Clock,
) : AdminNotificationClaimPort {
    override fun candidates(
        now: OffsetDateTime,
        limit: Int,
        budget: AdminNotificationDbBudget,
    ): List<Long> =
        sql
            .fetch(
                budget,
                """
                SELECT id FROM admin_notification_dispatches
                WHERE status IN ('ACCEPTED','PROCESSING') AND next_process_at <= ?::timestamptz
                ORDER BY next_process_at, id LIMIT ?
                """.trimIndent(),
                now,
                limit,
            ).map { requireNotNull(it.get("id", Long::class.java)) }

    override fun claim(
        dispatchId: Long,
        size: Int,
        lease: Duration,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationClaim {
        val token = UUID.randomUUID()
        if (!states.lock(dispatchId, true, budget)) return AdminNotificationClaim(dispatchId, token, emptyList())
        // 발송 잠금 뒤 시각으로 처리권을 만든다. 대상 자격을 다시 조회하지 않는다.
        val now = OffsetDateTime.now(clock)
        val accounts =
            sql
                .fetch(
                    budget,
                    """
                    WITH picked AS (
                        SELECT account_id FROM admin_notification_recipients
                        WHERE dispatch_id = ? AND status IN ('PENDING','RETRY_WAIT') AND next_attempt_at <= ?::timestamptz
                        ORDER BY account_id LIMIT ? FOR UPDATE SKIP LOCKED
                    )
                    UPDATE admin_notification_recipients r SET status = 'PROCESSING', claim_token = ?::uuid,
                        lease_expires_at = ?::timestamptz, next_attempt_at = NULL, failure_code = NULL,
                        attempt_count = r.attempt_count + 1, total_attempt_count = r.total_attempt_count + 1, updated_at = ?::timestamptz
                    FROM picked p WHERE r.dispatch_id = ? AND r.account_id = p.account_id RETURNING r.account_id
                    """.trimIndent(),
                    dispatchId,
                    now,
                    size,
                    token,
                    now.plus(lease),
                    now,
                    dispatchId,
                ).map { requireNotNull(it.get("account_id", Long::class.java)) }
        // 명단을 확보하지 못했어도 미래 due/lease를 반영해 빈 후보의 반복 독점을 피한다.
        states.refresh(dispatchId, 0, 0, OffsetDateTime.now(clock), budget)
        return AdminNotificationClaim(dispatchId, token, accounts)
    }
}
