package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** recipient 변경에 앞선 발송 잠금과 실제 전이 집계/다음 회전 시각만 담당한다. */
@Component
class AdminNotificationDispatchStateWriter(
    private val sql: AdminNotificationSqlExecutor,
) {
    /**
     * 미완료 발송의 첫 잠금을 확보한다.
     * @param dispatchId 처리할 발송 ID
     * @param skipLocked true는 후보 경쟁을 기다리지 않으며 false는 전달/실패의 같은 발송 잠금을 기다린다.
     * @param budget 현재 거래 예산
     * @return 잠금 확보 true, 부재/종료 또는 건너뛴 잠금이면 false
     */
    fun lock(
        dispatchId: Long,
        skipLocked: Boolean,
        budget: AdminNotificationDbBudget,
    ): Boolean =
        sql
            .fetch(
                budget,
                "SELECT id FROM admin_notification_dispatches WHERE id = ? AND status IN ('ACCEPTED','PROCESSING') FOR UPDATE" +
                    if (skipLocked) " SKIP LOCKED" else "",
                dispatchId,
            ).isNotEmpty()

    /**
     * 실제 전이 수와 다음 처리 시각을 잠근 발송에 반영한다.
     * @param dispatchId 이 거래가 먼저 잠근 발송 ID
     * @param delivered 실제 새 DELIVERED 수
     * @param failed 실제 새 FAILED 수
     * @param now 이번 처리 종료/후보 회전 기준시각
     * @param budget 같은 거래 예산
     * @throws IllegalStateException 잠근 발송 갱신 결과가 없을 때
     */
    fun refresh(
        dispatchId: Long,
        delivered: Long,
        failed: Long,
        now: OffsetDateTime,
        budget: AdminNotificationDbBudget,
    ) {
        // 오래된 pending 시각으로 되돌리지 않아 다음 후보 조회에서 다른 발송도 앞에 올 수 있게 한다.
        // 미래 retry/lease는 앞당기지 않으며 두 부분 index의 첫 시각만 읽는다.
        check(
            sql
                .fetch(
                    budget,
                    """
                    WITH totals AS (
                        SELECT id, recipient_count, delivered_count + ? AS delivered, failed_count + ? AS failed
                        FROM admin_notification_dispatches WHERE id = ?
                    ), due AS (
                        (SELECT next_attempt_at AS at FROM admin_notification_recipients
                         WHERE dispatch_id = ? AND status IN ('PENDING','RETRY_WAIT') ORDER BY next_attempt_at, account_id LIMIT 1)
                        UNION ALL
                        (SELECT lease_expires_at AS at FROM admin_notification_recipients
                         WHERE dispatch_id = ? AND status = 'PROCESSING' ORDER BY lease_expires_at, account_id LIMIT 1)
                    )
                    UPDATE admin_notification_dispatches d SET
                        delivered_count = t.delivered, failed_count = t.failed, revision = d.revision + 1,
                        status = CASE WHEN t.recipient_count - t.delivered - t.failed > 0 THEN 'PROCESSING'
                            WHEN t.failed = 0 THEN 'COMPLETED' WHEN t.delivered = 0 THEN 'FAILED' ELSE 'PARTIALLY_FAILED' END,
                        completed_at = CASE WHEN t.recipient_count - t.delivered - t.failed = 0 THEN ?::timestamptz ELSE NULL END,
                        next_process_at = CASE WHEN t.recipient_count - t.delivered - t.failed > 0
                            THEN greatest(?::timestamptz, (SELECT min(at) FROM due)) ELSE NULL END
                    FROM totals t WHERE d.id = t.id RETURNING d.id
                    """.trimIndent(),
                    delivered,
                    failed,
                    dispatchId,
                    dispatchId,
                    dispatchId,
                    now,
                    now,
                ).size == 1,
        ) {
            "잠근 관리자 발송의 집계를 갱신할 수 없습니다."
        }
    }
}
