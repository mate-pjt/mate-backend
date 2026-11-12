package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderCandidate
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderCandidatePort
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderDbBudget
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderRecipient
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 마감 인덱스 범위와 활성 등록 마지막 키을 DB에서 적용하며 사용자·공고 전체를 JVM으로 적재하지 않는다. */
@Repository
class BidDeadlineReminderCandidatePersistenceAdapter(
    private val sql: BidDeadlineReminderSqlExecutor,
) : BidDeadlineReminderCandidatePort {
    override fun findNext(
        now: OffsetDateTime,
        after: BidDeadlineReminderCandidate?,
        budget: BidDeadlineReminderDbBudget,
    ): BidDeadlineReminderCandidate? {
        // 규칙별 가장 이른 후보만 가져온 뒤 전체의 첫 후보를 고른다. 마감 열 자체에 범위를 건다.
        val row =
            sql
                .fetch(
                    budget,
                    """
                    SELECT n.id AS notice_id, r.id AS rule_id, r.revision, r.offset_minutes, n.bid_end_date
                    FROM bid_deadline_reminder_rules r
                    CROSS JOIN LATERAL (
                        SELECT n.id, n.bid_end_date
                        FROM bid_notices n
                        WHERE n.bid_end_date > ?::timestamptz
                          AND n.bid_end_date <= ?::timestamptz + r.offset_minutes * interval '1 minute'
                          AND n.deleted_at IS NULL AND n.status <> 'CANCELLED'
                          AND n.deadline_reminder_eligible_from <= n.bid_end_date - r.offset_minutes * interval '1 minute'
                          AND r.effective_from <= n.bid_end_date - r.offset_minutes * interval '1 minute'
                          AND EXISTS (SELECT 1 FROM bid_notice_user_publications p WHERE p.bid_notice_id = n.id)
                          AND (?::timestamptz IS NULL OR (n.bid_end_date, n.id, r.id) > (?::timestamptz, ?::bigint, ?::bigint))
                          AND EXISTS (
                              SELECT 1 FROM account_bid_notice_alerts a
                              JOIN accounts u ON u.id = a.account_id AND u.status = 'ACTIVE' AND u.deleted_at IS NULL
                              WHERE a.bid_notice_id = n.id AND a.disabled_at IS NULL
                                AND a.registered_at <= n.bid_end_date - r.offset_minutes * interval '1 minute'
                                AND NOT EXISTS (SELECT 1 FROM account_notification_settings s WHERE s.account_id = a.account_id AND s.detail_alerts_enabled = false)
                                AND NOT EXISTS (SELECT 1 FROM bid_deadline_reminder_deliveries d
                                    WHERE d.account_id = a.account_id AND d.bid_notice_id = n.id
                                      AND d.deadline_at = n.bid_end_date AND d.offset_minutes = r.offset_minutes)
                          )
                        ORDER BY n.bid_end_date, n.id LIMIT 1
                    ) n
                    WHERE r.deleted_at IS NULL
                    ORDER BY n.bid_end_date, n.id, r.id LIMIT 1
                    """.trimIndent(),
                    now,
                    now,
                    after?.deadline,
                    after?.deadline,
                    after?.noticeId,
                    after?.ruleId,
                ).firstOrNull() ?: return null
        return BidDeadlineReminderCandidate(
            row.get("notice_id", Long::class.java)!!,
            row.get("rule_id", Long::class.java)!!,
            row.get("revision", Long::class.java)!!,
            row.get("offset_minutes", Int::class.java)!!,
            row.get("bid_end_date", OffsetDateTime::class.java)!!,
        )
    }

    override fun findRecipients(
        candidate: BidDeadlineReminderCandidate,
        now: OffsetDateTime,
        after: BidDeadlineReminderRecipient?,
        limit: Int,
        budget: BidDeadlineReminderDbBudget,
    ): List<BidDeadlineReminderRecipient> {
        require(limit in 1..200)
        // 등록 인덱스 순서로 다음 페이지를 읽어, 앞서 전달한 행을 매번 처음부터 검사하지 않는다.
        return sql
            .fetch(
                budget,
                """
                SELECT a.account_id, a.registered_at
                FROM bid_notices n
                JOIN bid_deadline_reminder_rules r ON r.id = ? AND r.revision = ? AND r.deleted_at IS NULL
                JOIN account_bid_notice_alerts a ON a.bid_notice_id = n.id AND a.disabled_at IS NULL
                JOIN accounts u ON u.id = a.account_id AND u.status = 'ACTIVE' AND u.deleted_at IS NULL
                WHERE n.id = ? AND n.bid_end_date = ?::timestamptz
                  AND n.bid_end_date > ?::timestamptz
                  AND n.bid_end_date <= ?::timestamptz + r.offset_minutes * interval '1 minute'
                  AND n.deleted_at IS NULL AND n.status <> 'CANCELLED'
                  AND EXISTS (SELECT 1 FROM bid_notice_user_publications p WHERE p.bid_notice_id = n.id)
                  AND n.deadline_reminder_eligible_from <= n.bid_end_date - r.offset_minutes * interval '1 minute'
                  AND r.effective_from <= n.bid_end_date - r.offset_minutes * interval '1 minute'
                  AND a.registered_at <= n.bid_end_date - r.offset_minutes * interval '1 minute'
                  AND NOT EXISTS (SELECT 1 FROM account_notification_settings s WHERE s.account_id = a.account_id AND s.detail_alerts_enabled = false)
                  AND (?::timestamptz IS NULL OR (a.registered_at, a.account_id) > (?::timestamptz, ?::bigint))
                  AND NOT EXISTS (SELECT 1 FROM bid_deadline_reminder_deliveries d
                      WHERE d.account_id = a.account_id AND d.bid_notice_id = n.id
                        AND d.deadline_at = n.bid_end_date AND d.offset_minutes = r.offset_minutes)
                ORDER BY a.registered_at, a.account_id LIMIT ?
                """.trimIndent(),
                candidate.ruleId,
                candidate.ruleRevision,
                candidate.noticeId,
                candidate.deadline,
                now,
                now,
                after?.registeredAt,
                after?.registeredAt,
                after?.accountId,
                limit,
            ).map {
                BidDeadlineReminderRecipient(
                    it.get("account_id", Long::class.java)!!,
                    it.get("registered_at", OffsetDateTime::class.java)!!,
                )
            }
    }
}
