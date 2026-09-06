package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderDbBudget
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderSaveCommand
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderSaveResult
import org.springframework.stereotype.Component

/** 최대 200명 알림과 전달 기록을 같은 트랜잭션에 쓰고 실제 INSERT 결과로 중복을 구분한다. */
@Component
class BidDeadlineReminderBulkWriter(
    private val sql: BidDeadlineReminderSqlExecutor,
) {
    /**
     * 새 알림의 ID를 회수하고 전달 기록을 연결한다.
     * @param command 재확인된 수신자, DB 마감과 당시 규칙·문구
     * @param budget 호출자의 트랜잭션 예산
     * @return 커밋 전 신규 저장 수와 검증된 기존 전달 수
     * @throws IllegalArgumentException 수신자가 200명을 넘거나 계정 ID가 중복되면 실패한다.
     * @throws IllegalStateException 기존 알림과 전달 연결이 불일치하거나 저장 건수가 다르면 전체 롤백하도록 실패한다.
     */
    fun save(
        command: BidDeadlineReminderSaveCommand,
        budget: BidDeadlineReminderDbBudget,
    ): BidDeadlineReminderSaveResult {
        require(command.accountIds.size <= 200 && command.accountIds.distinct().size == command.accountIds.size)
        if (command.accountIds.isEmpty()) return BidDeadlineReminderSaveResult(0, 0)
        val candidate = command.candidate
        // DB에서 읽은 마감의 동일 순간을 UTC로 표현해 시간대 차이·표시 단위가 중복 판별 키를 갈라놓지 않게 한다.
        val key = "BID_NOTICE_DEADLINE_REMINDER:${candidate.noticeId}:${candidate.deadline.toInstant()}:${candidate.offsetMinutes}"
        val inserted =
            sql.fetch(
                budget,
                """
                INSERT INTO account_notifications (account_id, type, resource_id, deduplication_key,
                    title_snapshot, body_snapshot, action_path_snapshot, created_at)
                SELECT account_id, 'BID_NOTICE_DEADLINE_REMINDER', ?, ?, ?, ?, ?, ?::timestamptz
                FROM unnest(?::bigint[]) AS recipients(account_id)
                ON CONFLICT (account_id, deduplication_key) DO NOTHING
                RETURNING id, account_id
                """.trimIndent(),
                candidate.noticeId,
                key,
                command.message.title,
                command.message.body,
                command.message.actionPath,
                command.now,
                command.accountIds.toTypedArray(),
            )
        val insertedIds = inserted.associate { it.get("account_id", Long::class.java)!! to it.get("id", Long::class.java)!! }
        val conflicts = command.accountIds.filterNot { insertedIds.containsKey(it) }
        validateExisting(command, key, conflicts, budget)

        if (insertedIds.isNotEmpty()) {
            // INSERT RETURNING에서 받은 계정과 ID만 연결한다. 전달 충돌은 무시하지 않아 새 알림만 남는 것을 막는다.
            val deliveries =
                sql.fetch(
                    budget,
                    """
                    INSERT INTO bid_deadline_reminder_deliveries (account_id, bid_notice_id, deadline_at, offset_minutes,
                        rule_id, rule_revision, interval_value, interval_unit, scheduled_at, delivered_at, notification_id)
                    SELECT account_id, ?, ?::timestamptz, ?, ?, ?, ?, ?, ?::timestamptz, ?::timestamptz, notification_id
                    FROM unnest(?::bigint[], ?::bigint[]) AS recipients(account_id, notification_id)
                    RETURNING account_id
                    """.trimIndent(),
                    candidate.noticeId,
                    candidate.deadline,
                    candidate.offsetMinutes,
                    candidate.ruleId,
                    command.rule.revision,
                    command.rule.interval.value,
                    command.rule.interval.unit.name,
                    candidate.deadline.minusMinutes(candidate.offsetMinutes.toLong()),
                    command.now,
                    insertedIds.keys.toTypedArray(),
                    insertedIds.values.toTypedArray(),
                )
            check(deliveries.size == insertedIds.size) { "마감 알림과 전달 기록 저장 건수가 다릅니다." }
        }
        return BidDeadlineReminderSaveResult(insertedIds.size, conflicts.size)
    }

    /** 정상 중복은 알림과 전달이 이미 함께 커밋된 사건뿐이다. 누락된 기록을 임의 복구하거나 과거 문구를 덮어쓰지 않는다. */
    private fun validateExisting(
        command: BidDeadlineReminderSaveCommand,
        key: String,
        accountIds: List<Long>,
        budget: BidDeadlineReminderDbBudget,
    ) {
        if (accountIds.isEmpty()) return
        val candidate = command.candidate
        val rows =
            sql.fetch(
                budget,
                """
                SELECT a.account_id, a.id, a.resource_id, a.type, d.notification_id
                FROM account_notifications a
                LEFT JOIN bid_deadline_reminder_deliveries d
                  ON d.account_id = a.account_id AND d.bid_notice_id = ?
                 AND d.deadline_at = ?::timestamptz AND d.offset_minutes = ?
                WHERE a.account_id = ANY(?::bigint[]) AND a.deduplication_key = ?
                """.trimIndent(),
                candidate.noticeId,
                candidate.deadline,
                candidate.offsetMinutes,
                accountIds.toTypedArray(),
                key,
            )
        check(
            rows.size == accountIds.size &&
                rows.all {
                    it.get("id", Long::class.java) == it.get("notification_id", Long::class.java) &&
                        it.get("resource_id", Long::class.java) == candidate.noticeId &&
                        it.get("type", String::class.java) == "BID_NOTICE_DEADLINE_REMINDER"
                },
        ) { "기존 마감 알림과 전달 기록의 연결이 일치하지 않습니다." }
    }
}
