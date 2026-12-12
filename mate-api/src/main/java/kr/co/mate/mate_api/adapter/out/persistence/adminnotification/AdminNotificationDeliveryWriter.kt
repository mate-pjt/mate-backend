package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.adapter.out.persistence.notification.AccountNotificationAvailableAt
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationClaim
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 잠금과 처리권 확인을 마친 최대 200명에게 당시 DB 문구를 복사하고 엄격하게 같은 사건인지 확인한다. */
@Component
class AdminNotificationDeliveryWriter(
    private val sql: AdminNotificationSqlExecutor,
) {
    /**
     * 알림과 수신자 전달 상태를 같은 거래에서 저장한다.
     * @param claim 현재 거래가 잠금 아래 확인한 발송/처리권
     * @param accounts 아직 소유한 계정 ID만 담은 최대 200개 목록
     * @param now 권한 확인 후 얻은 전달 기준시각
     * @param budget 같은 전달 거래 예산
     * @return 실제 완료 전이 수
     * @throws IllegalStateException 기존 중복 사건의 내용/ID 또는 전이 수가 다르면 전체 rollback한다.
     */
    fun write(
        claim: AdminNotificationClaim,
        accounts: List<Long>,
        now: OffsetDateTime,
        budget: AdminNotificationDbBudget,
    ): Long {
        if (accounts.isEmpty()) return 0
        val marks = accounts.joinToString(",") { "?" }
        // 특정 계정+dedup unique만 충돌 처리한다. 기존 알림은 UPDATE하지 않아 읽음과 원문이 보존된다.
        sql.fetch(
            budget,
            """
            WITH inserted AS (
                INSERT INTO account_notifications(account_id, type, resource_id, deduplication_key,
                    title_snapshot, body_snapshot, action_path_snapshot, created_at, available_at)
                SELECT r.account_id, 'ADMIN_DIRECT_NOTIFICATION', d.id, 'ADMIN_DIRECT_NOTIFICATION:' || d.id,
                    d.title, d.body, d.action_path, ?::timestamptz,
                    ${AccountNotificationAvailableAt.sql("r.account_id", "?::timestamptz", "?::timestamptz")}
                FROM admin_notification_dispatches d
                JOIN admin_notification_recipients r ON r.dispatch_id = d.id
                WHERE d.id = ? AND r.status = 'PROCESSING' AND r.claim_token = ?::uuid AND r.account_id IN ($marks)
                ON CONFLICT (account_id, deduplication_key) DO NOTHING RETURNING 1
            ) SELECT count(*) FROM inserted
            """.trimIndent(),
            now,
            now,
            AccountNotificationAvailableAt.heldUntil(now),
            claim.dispatchId,
            claim.token,
            *accounts.toTypedArray(),
        )

        // 충돌 행도 별도 문장에서 다시 읽는다. 같은 계정·사건·문구·경로·양수 ID인 경우만 완료시킨다.
        val changed =
            sql
                .fetch(
                    budget,
                    """
                    WITH updated AS (
                        UPDATE admin_notification_recipients r SET status = 'DELIVERED', notification_id = n.id,
                            delivered_at = ?::timestamptz, updated_at = ?::timestamptz, claim_token = NULL, lease_expires_at = NULL,
                            next_attempt_at = NULL, failure_code = NULL
                        FROM account_notifications n, admin_notification_dispatches d
                        WHERE r.dispatch_id = ? AND d.id = r.dispatch_id AND r.status = 'PROCESSING'
                            AND r.claim_token = ?::uuid AND r.account_id IN ($marks)
                            AND n.id > 0 AND n.account_id = r.account_id AND n.type = 'ADMIN_DIRECT_NOTIFICATION'
                            AND n.resource_id = d.id AND n.deduplication_key = 'ADMIN_DIRECT_NOTIFICATION:' || d.id
                            AND n.title_snapshot IS NOT DISTINCT FROM d.title
                            AND n.body_snapshot IS NOT DISTINCT FROM d.body
                            AND n.action_path_snapshot IS NOT DISTINCT FROM d.action_path
                            AND r.notification_id IS NULL
                        RETURNING 1
                    ) SELECT count(*) AS total FROM updated
                    """.trimIndent(),
                    now,
                    now,
                    claim.dispatchId,
                    claim.token,
                    *accounts.toTypedArray(),
                ).single()
                .get("total", Long::class.java)
        check(changed == accounts.size.toLong()) { "알림 사건 또는 처리권의 저장 결과가 일치하지 않습니다." }
        return requireNotNull(changed)
    }
}
