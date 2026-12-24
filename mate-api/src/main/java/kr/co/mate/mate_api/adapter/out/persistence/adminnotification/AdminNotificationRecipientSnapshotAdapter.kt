package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecipientSnapshotPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationSnapshotResult
import kr.co.mate.mate_api.application.port.out.adminnotification.CopyAdminNotificationRecipientsCommand
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import org.springframework.stereotype.Repository

/** 대상 존재·표시 요약·전체 명단을 한 문장 snapshot에서 읽고 실제 저장 건수만 JVM으로 반환한다. */
@Repository
class AdminNotificationRecipientSnapshotAdapter(
    private val sql: AdminNotificationSqlExecutor,
) : AdminNotificationRecipientSnapshotPort {
    /** 선택 대상 CTE와 EXISTS를 공유해 회사 0명/대상 부재를 구분하고 소속 중복을 계정 수에 더하지 않는다. */
    override fun copy(
        command: CopyAdminNotificationRecipientsCommand,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationSnapshotResult {
        val selected =
            when (command.target.type) {
                AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS -> "SELECT NULL::bigint AS id, '전체 활성 사용자'::text AS summary"
                AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS ->
                    "SELECT id, company_name AS summary FROM companies WHERE id = ? AND deleted_at IS NULL"
                // 탈퇴와 겹치면 끝날 때까지 기다렸다가 다시 읽는다. 잠그지 않으면 탈퇴한 사용자의 이름이 발송 이력에 남는다.
                AdminNotificationTargetType.ACCOUNT ->
                    "SELECT id, coalesce(name, email) AS summary FROM accounts WHERE id = ? AND status = 'ACTIVE' AND deleted_at IS NULL FOR SHARE"
            }
        val eligibility =
            when (command.target.type) {
                AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS -> "TRUE"
                AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS ->
                    "EXISTS (SELECT 1 FROM company_memberships m WHERE m.account_id = a.id AND m.company_id = (SELECT id FROM selected) AND m.status = 'ACTIVE')"
                AdminNotificationTargetType.ACCOUNT -> "a.id = (SELECT id FROM selected)"
            }
        val bindings = mutableListOf<Any?>()
        if (command.target.type == AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS) bindings.add(command.target.companyId)
        if (command.target.type == AdminNotificationTargetType.ACCOUNT) bindings.add(command.target.accountId)
        bindings.addAll(listOf(command.dispatchId, command.now, command.now))
        // 시각이 문자열로 바인딩되어도 INSERT SELECT가 올바른 타입을 쓰도록 SQL에 timestamptz를 명시한다.
        // RETURNING은 DB 내부 count에만 사용한다. 대상 수와 관계없이 JVM에는 결과 한 행만 온다.
        val row =
            sql
                .fetch(
                    budget,
                    """
                    WITH selected AS MATERIALIZED ($selected),
                    copied AS (
                        INSERT INTO admin_notification_recipients(dispatch_id, account_id, next_attempt_at, updated_at)
                        SELECT ?, a.id, ?::timestamptz, ?::timestamptz FROM accounts a
                        WHERE a.status = 'ACTIVE' AND a.deleted_at IS NULL
                          AND EXISTS (SELECT 1 FROM selected) AND $eligibility
                        RETURNING 1
                    )
                    SELECT EXISTS (SELECT 1 FROM selected) AS target_exists,
                        (SELECT summary FROM selected) AS target_summary,
                        (SELECT count(*) FROM copied) AS recipient_count
                    """.trimIndent(),
                    *bindings.toTypedArray(),
                ).single()
        return AdminNotificationSnapshotResult(
            requireNotNull(row.get("target_exists", Boolean::class.java)),
            row.get("target_summary", String::class.java),
            requireNotNull(row.get("recipient_count", Long::class.java)),
        )
    }
}
