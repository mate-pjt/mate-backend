package kr.co.mate.mate_api.adapter.out.persistence.news

import kr.co.mate.mate_api.application.port.out.news.NewsNotificationClaim
import kr.co.mate.mate_api.application.port.out.news.NewsNotificationOutboxPort
import kr.co.mate.mate_api.application.port.out.news.NewsNotificationOutcome
import kr.co.mate.mate_api.application.port.out.news.NewsNotificationSnapshot
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** DB에서 한 번만 최초 발행 스냅샷을 만들고, 잠시 유효한 토큰으로 결과 저장자를 구분한다. */
@Repository
class NewsNotificationOutboxAdapter(
    private val dsl: DSLContext,
) : NewsNotificationOutboxPort {
    override fun enqueue(
        snapshot: NewsNotificationSnapshot,
        now: OffsetDateTime,
    ) {
        // 같은 글에 두 행이 생기는 것은 성공으로 숨기지 않는다. 발행과 같은 거래를 되돌려 불일치를 막는다.
        dsl.execute(
            """
            INSERT INTO mate_news_notification_outbox(
                article_id, request_key, title, body, action_path, publisher_principal, publisher_operator_id,
                next_attempt_at, created_at, updated_at
            ) VALUES (?, ?::uuid, ?, ?, ?, ?, ?, ?::timestamptz, ?::timestamptz, ?::timestamptz)
            """.trimIndent(),
            snapshot.articleId,
            snapshot.requestKey,
            snapshot.title,
            snapshot.body,
            snapshot.actionPath,
            snapshot.publisherPrincipal,
            snapshot.publisherOperatorId,
            now,
            now,
            now,
        )
    }

    override fun claim(
        now: OffsetDateTime,
        leaseUntil: OffsetDateTime,
        token: UUID,
    ): NewsNotificationClaim? {
        // 후보 선택·조건 잠금·실행 권한 부여를 한 문장으로 묶어 병렬 실행에서도 다른 행만 맡을 수 있게 한다.
        val row =
            dsl.fetchOne(
                """
                WITH due AS (
                    SELECT article_id FROM mate_news_notification_outbox
                    WHERE created_at > ?::timestamptz
                        AND ((state = 'WAITING' AND next_attempt_at <= ?::timestamptz)
                            OR (state = 'CLAIMED' AND lease_until <= ?::timestamptz))
                    ORDER BY coalesce(next_attempt_at, lease_until), article_id
                    LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE mate_news_notification_outbox AS job
                SET state = 'CLAIMED', next_attempt_at = NULL, claim_token = ?::uuid,
                    lease_until = ?::timestamptz, updated_at = ?::timestamptz
                FROM due
                WHERE job.article_id = due.article_id
                RETURNING job.*
                """.trimIndent(),
                now.minus(ANNOUNCEABLE_FOR),
                now,
                now,
                token,
                leaseUntil,
                now,
            ) ?: return null
        return NewsNotificationClaim(
            snapshot =
                NewsNotificationSnapshot(
                    articleId = requireNotNull(row.get("article_id", Long::class.javaObjectType)),
                    requestKey = requireNotNull(row.get("request_key", UUID::class.java)),
                    title = requireNotNull(row.get("title", String::class.java)),
                    body = requireNotNull(row.get("body", String::class.java)),
                    actionPath = requireNotNull(row.get("action_path", String::class.java)),
                    publisherPrincipal = requireNotNull(row.get("publisher_principal", String::class.java)),
                    publisherOperatorId = row.get("publisher_operator_id", Long::class.javaObjectType),
                ),
            token = token,
            failureCount = requireNotNull(row.get("failure_count", Int::class.javaObjectType)),
        )
    }

    override fun finish(
        claim: NewsNotificationClaim,
        outcome: NewsNotificationOutcome,
        now: OffsetDateTime,
    ): Boolean {
        val state =
            when (outcome) {
                is NewsNotificationOutcome.Accepted -> "ACCEPTED"
                is NewsNotificationOutcome.Retry -> "WAITING"
                NewsNotificationOutcome.SkippedNoRecipients -> "SKIPPED_NO_RECIPIENTS"
                NewsNotificationOutcome.Failed -> "FAILED"
            }
        val retry = outcome as? NewsNotificationOutcome.Retry
        val dispatchId = (outcome as? NewsNotificationOutcome.Accepted)?.dispatchId
        return dsl.execute(
            """
            UPDATE mate_news_notification_outbox
            SET state = ?, dispatch_id = ?, failure_count = ?, next_attempt_at = ?::timestamptz,
                claim_token = NULL, lease_until = NULL, updated_at = ?::timestamptz
            WHERE article_id = ? AND state = 'CLAIMED' AND claim_token = ?::uuid
            """.trimIndent(),
            state,
            dispatchId,
            retry?.failureCount ?: claim.failureCount,
            retry?.dueAt,
            now,
            claim.snapshot.articleId,
            claim.token,
        ) == 1
    }

    private companion object {
        /** 처리가 오래 멈췄다가 다시 시작해도 지난 소식이 한꺼번에 나가지 않게 하는 기한이다. */
        val ANNOUNCEABLE_FOR: Duration = Duration.ofDays(1)
    }
}
