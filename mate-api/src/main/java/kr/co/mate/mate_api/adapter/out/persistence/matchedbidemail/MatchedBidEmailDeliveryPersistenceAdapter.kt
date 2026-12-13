package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeParticipationRegionCurrentPublicationReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.toParticipationRegionDisplayName
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailAttempt
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailClaim
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDeliveryPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailListing
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailResult
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailVisibleCards
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailJobStatus
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailRetryDecision
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.ResultQuery
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** 작업 행을 먼저 잠그고 시도 행을 갱신하여 정리·시작·늦은 완료가 같은 순서로 충돌을 해결한다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class MatchedBidEmailDeliveryPersistenceAdapter(
    private val dsl: DSLContext,
    private val cards: MatchedBidEmailSnapshotSerializer,
    private val attempts: MatchedBidEmailAttemptSerializer,
    private val regions: BidNoticeParticipationRegionCurrentPublicationReader,
) : MatchedBidEmailDeliveryPort {
    override fun limit(limits: MatchedBidEmailDatabaseLimits) {
        dsl.fetch(
            "SELECT set_config('statement_timeout', ?, true), set_config('lock_timeout', ?, true)",
            "${limits.statementTimeout.toMillis()}ms",
            "${limits.lockTimeout.toMillis()}ms",
        )
    }

    override fun cleanup(
        now: Instant,
        staleSending: Duration,
        count: Int,
    ): Int {
        // 회차를 제한하지 않아 다음 회차 이후에도 남은 시작 기록을 닫는다. 다른 처리자의 행은 기다리지 않는다.
        val rows = cleanupSelection(now, staleSending, count).fetch()
        rows.forEach { row ->
            val id = row.get("id", Long::class.java)!!
            if (row.get("status", String::class.java) == "SENDING") {
                check(
                    dsl.execute(
                        """
                        UPDATE matched_bid_email_attempts SET status='UNKNOWN',finished_at=GREATEST(started_at,?::timestamptz),
                            error_kind='STALE_SENDING'
                        WHERE job_id=? AND token=? AND attempt_no=? AND status='SENDING'
                        """.trimIndent(),
                        now.atOffset(ZoneOffset.UTC),
                        id,
                        row.get("claim_token", UUID::class.java),
                        row.get("attempt_count", Int::class.java),
                    ) == 1,
                )
                dsl.execute(
                    """
                    UPDATE account_matched_bid_email_jobs SET status='UNKNOWN',completed_at=GREATEST(updated_at,?::timestamptz),
                        updated_at=GREATEST(updated_at,?::timestamptz),error_kind='STALE_SENDING' WHERE id=?
                    """.trimIndent(),
                    now.atOffset(ZoneOffset.UTC),
                    now.atOffset(ZoneOffset.UTC),
                    id,
                )
            } else {
                dsl.execute(
                    """
                    UPDATE account_matched_bid_email_jobs SET status='EXPIRED',claim_token=NULL,claim_expires_at=NULL,next_attempt_at=NULL,
                        completed_at=GREATEST(updated_at,?::timestamptz),updated_at=GREATEST(updated_at,?::timestamptz),error_kind=NULL WHERE id=?
                    """.trimIndent(),
                    now.atOffset(ZoneOffset.UTC),
                    now.atOffset(ZoneOffset.UTC),
                    id,
                )
            }
        }
        return rows.size
    }

    override fun claim(
        window: MatchedBidEmailWindow,
        now: Instant,
        lease: Duration,
        excludedIds: Set<Long>,
    ): MatchedBidEmailClaim? {
        // 제외 ID를 배열로 바인딩하고 현재 회차만 확보한다. 이미 시작한 SENDING은 재확보하지 않는다.
        val row = claimSelection(window, now, excludedIds).fetchOne() ?: return null
        val token = UUID.randomUUID()
        val expires = now.plus(lease)
        val id = row.get("id", Long::class.java)!!
        dsl.execute(
            """
            UPDATE account_matched_bid_email_jobs SET status='CLAIMED',claim_token=?,claim_expires_at=?::timestamptz,
                next_attempt_at=NULL,updated_at=?::timestamptz,error_kind=NULL WHERE id=?
            """.trimIndent(),
            token,
            expires.atOffset(ZoneOffset.UTC),
            now.atOffset(ZoneOffset.UTC),
            id,
        )
        return MatchedBidEmailClaim(
            id,
            row.get("account_id", Long::class.java)!!,
            token,
            expires,
            row.get("attempt_count", Int::class.java)!!,
            window,
        )
    }

    override fun lockClaim(claim: MatchedBidEmailClaim): MatchedBidEmailClaim? =
        dsl
            .fetchOne(
                """
                SELECT j.id,j.account_id,j.claim_token,j.claim_expires_at,j.attempt_count,c.delivery_date
                FROM account_matched_bid_email_jobs j JOIN matched_bid_email_campaigns c ON c.id=j.campaign_id
                WHERE j.id=? AND j.account_id=? AND j.status='CLAIMED' AND j.claim_token=? FOR UPDATE OF j SKIP LOCKED
                """.trimIndent(),
                claim.jobId,
                claim.accountId,
                claim.token,
            )?.let(::toClaim)

    override fun isEnabled(accountId: Long): Boolean =
        dsl
            .fetchOne(
                "SELECT enabled FROM account_matched_bid_email_settings WHERE account_id=?",
                accountId,
            )?.get("enabled", Boolean::class.java) == true

    override fun visibleCards(jobId: Long): MatchedBidEmailVisibleCards {
        val rows =
            dsl.fetch(
                """
                SELECT i.bid_notice_id,i.notice_snapshot::text AS snapshot,
                       n.bid_ntce_no || '-' || n.bid_ntce_ord AS notice_number
                FROM account_matched_bid_email_items i
                JOIN bid_notice_user_publications p ON p.bid_notice_id=i.bid_notice_id
                JOIN bid_notices n ON n.id=i.bid_notice_id AND n.deleted_at IS NULL
                WHERE i.job_id=? ORDER BY i.bid_notice_id
                """.trimIndent(),
                jobId,
            )
        val visible =
            rows.map { row ->
                // 숨김 항목은 SQL에서 먼저 제외하고, 실제 공개 확인한 ID와 저장 내용의 링크 대상도 일치해야 한다.
                val card = cards.readCard(row.get("snapshot", String::class.java)!!)
                if (card.bidNoticeId != row.get("bid_notice_id", Long::class.java)) {
                    throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "맞춤 공고 이메일 저장 식별자가 일치하지 않습니다.")
                }
                card
            }
        val publications = regions.findByBidNoticeIds(visible.map { it.bidNoticeId })
        val listings =
            rows.associate { row ->
                val id = row.get("bid_notice_id", Long::class.java)!!
                val number = row.get("notice_number", String::class.java)!!
                id to MatchedBidEmailListing(number, publications[id].toParticipationRegionDisplayName() ?: "-")
            }
        return MatchedBidEmailVisibleCards(visible, listings)
    }

    override fun closeUnstarted(
        claim: MatchedBidEmailClaim,
        status: MatchedBidEmailJobStatus,
        now: Instant,
    ) {
        require(
            status in setOf(MatchedBidEmailJobStatus.EXPIRED, MatchedBidEmailJobStatus.INELIGIBLE, MatchedBidEmailJobStatus.SKIPPED_EMPTY),
        )
        check(
            dsl.execute(
                """
                UPDATE account_matched_bid_email_jobs SET status=?,claim_token=NULL,claim_expires_at=NULL,
                    completed_at=?::timestamptz,updated_at=?::timestamptz,error_kind=NULL
                WHERE id=? AND status='CLAIMED' AND claim_token=?
                """.trimIndent(),
                status.name,
                now.atOffset(ZoneOffset.UTC),
                now.atOffset(ZoneOffset.UTC),
                claim.jobId,
                claim.token,
            ) == 1,
        )
    }

    override fun begin(
        claim: MatchedBidEmailClaim,
        payload: MatchedBidEmailPayload,
        now: Instant,
    ): MatchedBidEmailAttempt {
        val number = claim.attemptCount + 1
        val snapshot = attempts.write(payload)
        // 현재 작업을 확보한 권한·만료시각·시도 수가 모두 맞을 때만 발송 시작 상태로 바꾼다.
        check(
            dsl.execute(
                """
                UPDATE account_matched_bid_email_jobs SET status='SENDING',claim_expires_at=NULL,attempt_count=?,updated_at=?::timestamptz
                WHERE id=? AND status='CLAIMED' AND claim_token=? AND claim_expires_at>?::timestamptz AND attempt_count=?
                """.trimIndent(),
                number,
                now.atOffset(ZoneOffset.UTC),
                claim.jobId,
                claim.token,
                now.atOffset(ZoneOffset.UTC),
                claim.attemptCount,
            ) == 1,
        )
        // 시작 상태만 남지 않도록 실제 수신 주소·발송 내용·시도 기록도 같은 저장 구간에 함께 남긴다.
        dsl.execute(
            """
            INSERT INTO matched_bid_email_attempts(job_id,attempt_no,token,recipient_email,payload_snapshot,started_at)
            VALUES (?,?,?,?,?::jsonb,?::timestamptz)
            """.trimIndent(),
            claim.jobId,
            number,
            claim.token,
            payload.recipient.value,
            snapshot,
            now.atOffset(ZoneOffset.UTC),
        )
        // 호출자는 이 저장 구간의 commit이 끝난 뒤 반환된 시도를 근거로 외부에 제출한다.
        return MatchedBidEmailAttempt(claim.jobId, number, claim.token, claim.window, payload)
    }

    override fun finish(
        attempt: MatchedBidEmailAttempt,
        outcome: MatchedBidEmailMailResult,
        decision: MatchedBidEmailRetryDecision,
        now: Instant,
    ): Boolean {
        val job =
            dsl.fetchOne("SELECT status,claim_token,attempt_count FROM account_matched_bid_email_jobs WHERE id=? FOR UPDATE", attempt.jobId)
                ?: return false
        val stored =
            dsl.fetchOne(
                "SELECT status,error_kind FROM matched_bid_email_attempts WHERE job_id=? AND attempt_no=? AND token=? FOR UPDATE",
                attempt.jobId,
                attempt.attemptNo,
                attempt.token,
            ) ?: return false
        val attemptStatus = stored.get("status", String::class.java)!!
        // commit 응답이 유실돼 같은 완료가 다시 오면 이미 남은 시도 결과만 확인한다. 새 외부 호출 권한은 만들지 않는다.
        if (attemptStatus == outcome.outcome.name && stored.get("error_kind", String::class.java) == outcome.reason?.name) return true
        if (job.get("claim_token", UUID::class.java) != attempt.token ||
            job.get("attempt_count", Int::class.java) != attempt.attemptNo
        ) {
            return false
        }
        val status = job.get("status", String::class.java)
        if (status != "SENDING" &&
            !(status == "UNKNOWN" && attemptStatus == "UNKNOWN" && outcome.outcome == MatchedBidEmailSendOutcome.ACCEPTED)
        ) {
            return false
        }
        if (attemptStatus != "SENDING" && attemptStatus != "UNKNOWN") return false
        val terminal = decision.status != MatchedBidEmailJobStatus.RETRY_WAIT
        val keepToken = decision.status in setOf(MatchedBidEmailJobStatus.SENT, MatchedBidEmailJobStatus.UNKNOWN)
        dsl.execute(
            """
            UPDATE matched_bid_email_attempts SET status=?,finished_at=GREATEST(started_at,?::timestamptz),error_kind=?
            WHERE job_id=? AND attempt_no=? AND token=?
            """.trimIndent(),
            outcome.outcome.name,
            now.atOffset(ZoneOffset.UTC),
            outcome.reason?.name,
            attempt.jobId,
            attempt.attemptNo,
            attempt.token,
        )
        dsl.execute(
            """
            UPDATE account_matched_bid_email_jobs SET status=?,claim_token=?::uuid,claim_expires_at=NULL,next_attempt_at=?::timestamptz,
                updated_at=GREATEST(updated_at,?::timestamptz),completed_at=CASE WHEN ? THEN GREATEST(updated_at,?::timestamptz) ELSE NULL END,error_kind=?
            WHERE id=? AND claim_token=? AND attempt_count=?
            """.trimIndent(),
            decision.status.name,
            if (keepToken) attempt.token else null,
            decision.nextAttemptAt?.atOffset(ZoneOffset.UTC),
            now.atOffset(ZoneOffset.UTC),
            terminal,
            now.atOffset(ZoneOffset.UTC),
            outcome.reason?.name,
            attempt.jobId,
            attempt.token,
            attempt.attemptNo,
        )
        return true
    }

    /**
     * 실제 정리에서 사용하는 잠금 조회다. 상태 IN 대신 개별 OR로 상태별 partial index 조건을 드러내 완료 이력 검사를 피한다.
     * 실행계획 검증도 같은 SQL을 사용하여 진단용 쿼리와 실행 경로가 갈라지지 않게 한다.
     */
    internal fun cleanupSelection(
        now: Instant,
        staleSending: Duration,
        count: Int,
    ): ResultQuery<Record> =
        dsl.resultQuery(
            """
            SELECT j.id,j.status,j.claim_token,j.attempt_count
            FROM account_matched_bid_email_jobs j JOIN matched_bid_email_campaigns c ON c.id=j.campaign_id
            WHERE (j.status='SENDING' AND j.updated_at<=?::timestamptz)
               OR ((j.status='PENDING' OR j.status='READY' OR j.status='RETRY_WAIT' OR j.status='CLAIMED')
                   AND c.window_end+INTERVAL '1 day'<=?::timestamptz)
            ORDER BY j.updated_at,j.id LIMIT ? FOR UPDATE OF j SKIP LOCKED
            """.trimIndent(),
            now.minus(staleSending).atOffset(ZoneOffset.UTC),
            now.atOffset(ZoneOffset.UTC),
            count,
        )

    /** 실제 확보에서 사용하는 최신 회차 조회다. 제외 목록은 값 바인딩하며 이미 외부 호출한 작업을 포함하지 않는다. */
    internal fun claimSelection(
        window: MatchedBidEmailWindow,
        now: Instant,
        excludedIds: Set<Long>,
    ): ResultQuery<Record> =
        dsl.resultQuery(
            """
            SELECT j.id,j.account_id,j.attempt_count,c.delivery_date
            FROM account_matched_bid_email_jobs j JOIN matched_bid_email_campaigns c ON c.id=j.campaign_id
            WHERE c.delivery_date=?::date AND NOT (j.id=ANY(?::bigint[]))
              AND (j.status='READY' OR (j.status='RETRY_WAIT' AND j.next_attempt_at<=?::timestamptz)
                   OR (j.status='CLAIMED' AND j.claim_expires_at<=?::timestamptz))
            ORDER BY j.id LIMIT 1 FOR UPDATE OF j SKIP LOCKED
            """.trimIndent(),
            window.deliveryDate,
            excludedIds.toTypedArray(),
            now.atOffset(ZoneOffset.UTC),
            now.atOffset(ZoneOffset.UTC),
        )

    /** 잠근 저장행의 만료 시각은 UTC Instant로 복원하여 다른 시간대의 worker도 같은 시작 권한을 판단한다. */
    private fun toClaim(row: Record): MatchedBidEmailClaim =
        MatchedBidEmailClaim(
            row.get("id", Long::class.java)!!,
            row.get("account_id", Long::class.java)!!,
            row.get("claim_token", UUID::class.java)!!,
            row.get("claim_expires_at", OffsetDateTime::class.java)!!.toInstant(),
            row.get("attempt_count", Int::class.java)!!,
            MatchedBidEmailWindow(row.get("delivery_date", LocalDate::class.java)!!),
        )
}
