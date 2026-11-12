package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderCandidate
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderDbBudget
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderDeliveryPort
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderLockedNotice
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderLockedRule
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderSaveCommand
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderSaveResult
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderInterval
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderUnit
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 전달 트랜잭션의 행 잠금·최종 자격 조회를 소유하고 저장은 전용 일괄 저장 객체에 맡긴다. */
@Repository
class BidDeadlineReminderDeliveryPersistenceAdapter(
    private val sql: BidDeadlineReminderSqlExecutor,
    private val writer: BidDeadlineReminderBulkWriter,
) : BidDeadlineReminderDeliveryPort {
    override fun lockAccounts(
        accountIds: List<Long>,
        budget: BidDeadlineReminderDbBudget,
    ): List<Long> {
        require(accountIds.size <= 200)
        return sql
            .fetch(budget, "SELECT id FROM accounts WHERE id = ANY(?::bigint[]) ORDER BY id FOR KEY SHARE", accountIds.toTypedArray())
            .map { it.get("id", Long::class.java)!! }
    }

    override fun lockRule(
        ruleId: Long,
        budget: BidDeadlineReminderDbBudget,
    ): BidDeadlineReminderLockedRule? {
        val row =
            sql
                .fetch(
                    budget,
                    "SELECT revision, interval_value, interval_unit, effective_from, deleted_at FROM bid_deadline_reminder_rules WHERE id = ? FOR SHARE",
                    ruleId,
                ).firstOrNull()
                ?: return null
        return BidDeadlineReminderLockedRule(
            row.get("revision", Long::class.java)!!,
            BidDeadlineReminderInterval.of(
                row.get("interval_value", Long::class.java)!!,
                BidDeadlineReminderUnit.valueOf(row.get("interval_unit", String::class.java)!!),
            ),
            row.get("effective_from", OffsetDateTime::class.java)!!,
            row.get("deleted_at", OffsetDateTime::class.java),
        )
    }

    override fun lockNotice(
        noticeId: Long,
        budget: BidDeadlineReminderDbBudget,
    ): BidDeadlineReminderLockedNotice? {
        val row =
            sql
                .fetch(
                    budget,
                    """
                    SELECT n.notice_name, n.bid_end_date, n.deadline_reminder_eligible_from,
                           (n.deleted_at IS NULL AND n.status <> 'CANCELLED' AND
                            EXISTS (SELECT 1 FROM bid_notice_user_publications p WHERE p.bid_notice_id = n.id)) AS available
                    FROM bid_notices n WHERE n.id = ? FOR UPDATE OF n
                    """.trimIndent(),
                    noticeId,
                ).firstOrNull() ?: return null
        return BidDeadlineReminderLockedNotice(
            row.get("notice_name", String::class.java)!!,
            row.get("bid_end_date", OffsetDateTime::class.java),
            row.get("deadline_reminder_eligible_from", OffsetDateTime::class.java),
            row.get("available", Boolean::class.java) == true,
        )
    }

    override fun lockAlerts(
        noticeId: Long,
        accountIds: List<Long>,
        budget: BidDeadlineReminderDbBudget,
    ) {
        sql.fetch(
            budget,
            "SELECT account_id FROM account_bid_notice_alerts WHERE bid_notice_id = ? AND account_id = ANY(?::bigint[]) ORDER BY account_id FOR UPDATE",
            noticeId,
            accountIds.toTypedArray(),
        )
    }

    override fun findEligibleAccounts(
        candidate: BidDeadlineReminderCandidate,
        accountIds: List<Long>,
        now: OffsetDateTime,
        budget: BidDeadlineReminderDbBudget,
    ): List<Long> =
        // 계정 KEY SHARE는 상태 변경을 고정하지 않는다. 모든 잠금 후 현재 활성 상태를 이 조회에서 판정한다.
        sql
            .fetch(
                budget,
                """
                SELECT a.account_id
                FROM bid_notices n
                JOIN bid_deadline_reminder_rules r ON r.id = ? AND r.revision = ? AND r.deleted_at IS NULL
                JOIN account_bid_notice_alerts a ON a.bid_notice_id = n.id AND a.disabled_at IS NULL
                JOIN accounts u ON u.id = a.account_id AND u.status = 'ACTIVE' AND u.deleted_at IS NULL
                WHERE n.id = ? AND n.bid_end_date = ?::timestamptz
                  AND n.bid_end_date > ?::timestamptz AND n.bid_end_date <= ?::timestamptz + r.offset_minutes * interval '1 minute'
                  AND n.deleted_at IS NULL AND n.status <> 'CANCELLED'
                  AND EXISTS (SELECT 1 FROM bid_notice_user_publications p WHERE p.bid_notice_id = n.id)
                  AND n.deadline_reminder_eligible_from <= n.bid_end_date - r.offset_minutes * interval '1 minute'
                  AND r.effective_from <= n.bid_end_date - r.offset_minutes * interval '1 minute'
                  AND a.registered_at <= n.bid_end_date - r.offset_minutes * interval '1 minute'
                  AND NOT EXISTS (SELECT 1 FROM account_notification_settings s WHERE s.account_id = a.account_id AND s.detail_alerts_enabled = false)
                  AND a.account_id = ANY(?::bigint[])
                ORDER BY a.account_id
                """.trimIndent(),
                candidate.ruleId,
                candidate.ruleRevision,
                candidate.noticeId,
                candidate.deadline,
                now,
                now,
                accountIds.toTypedArray(),
            ).map { it.get("account_id", Long::class.java)!! }

    override fun save(
        command: BidDeadlineReminderSaveCommand,
        budget: BidDeadlineReminderDbBudget,
    ): BidDeadlineReminderSaveResult = writer.save(command, budget)
}
