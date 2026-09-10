package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationClaim
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDeliveryPort
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.OffsetDateTime

/** 발송 잠금 뒤 현재 처리권만 전달 writer에 넘기고 집계도 같은 거래로 저장한다. */
@Repository
class AdminNotificationDeliveryAdapter(
    private val sql: AdminNotificationSqlExecutor,
    private val states: AdminNotificationDispatchStateWriter,
    private val writer: AdminNotificationDeliveryWriter,
    private val clock: Clock,
) : AdminNotificationDeliveryPort {
    override fun deliver(
        claim: AdminNotificationClaim,
        budget: AdminNotificationDbBudget,
    ): Long {
        if (claim.accountIds.isEmpty() || !states.lock(claim.dispatchId, false, budget)) return 0
        // 잠금 대기 뒤의 시각으로 유효성을 판단한다. 만료/새 token/DELIVERED는 writer에 전달하지 않는다.
        val now = OffsetDateTime.now(clock)
        val marks = claim.accountIds.joinToString(",") { "?" }
        val accounts =
            sql
                .fetch(
                    budget,
                    """
                    SELECT account_id FROM admin_notification_recipients
                    WHERE dispatch_id = ? AND status = 'PROCESSING' AND claim_token = ?::uuid AND lease_expires_at > ?::timestamptz
                        AND account_id IN ($marks)
                    ORDER BY account_id FOR UPDATE
                    """.trimIndent(),
                    claim.dispatchId,
                    claim.token,
                    now,
                    *claim.accountIds.toTypedArray(),
                ).map { requireNotNull(it.get("account_id", Long::class.java)) }
        if (accounts.isEmpty()) return 0
        // 발송 잠금이 전달 완료/만료 회수를 직렬화한다. 알림 저장 이후 집계 실패도 모두 rollback된다.
        val delivered = writer.write(claim, accounts, now, budget)
        states.refresh(claim.dispatchId, delivered, 0, OffsetDateTime.now(clock), budget)
        return delivered
    }
}
