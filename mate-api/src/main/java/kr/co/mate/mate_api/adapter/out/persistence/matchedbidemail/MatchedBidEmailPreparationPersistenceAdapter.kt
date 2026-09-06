package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.application.port.out.matchedbidemail.CompleteMatchedBidEmailPreparationCommand
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPendingJob
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPreparationPort
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailJobStatus
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_MATCHED_BID_EMAIL_JOBS
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** PENDING 행의 짧은 독점으로 중복 준비를 막고 조건·카드·상태를 함께 저장한다. SMTP 권한은 만들지 않는다. */
@Repository
class MatchedBidEmailPreparationPersistenceAdapter(
    private val dsl: DSLContext,
    private val serializer: MatchedBidEmailSnapshotSerializer,
) : MatchedBidEmailPreparationPort {
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    override fun nextPending(
        campaignId: Long,
        failedBefore: Instant,
        excludedIds: Set<Long>,
        limits: MatchedBidEmailDatabaseLimits,
    ): Long? {
        setLimits(limits)
        val jobs = ACCOUNT_MATCHED_BID_EMAIL_JOBS
        return dsl
            .select(jobs.ID)
            .from(jobs)
            .where(jobs.CAMPAIGN_ID.eq(campaignId))
            .and(jobs.STATUS.eq("PENDING"))
            .and(jobs.ERROR_KIND.isNull.or(jobs.UPDATED_AT.le(failedBefore.atOffset(ZoneOffset.UTC))))
            .and(if (excludedIds.isEmpty()) DSL.noCondition() else jobs.ID.notIn(excludedIds))
            .orderBy(DSL.`when`(jobs.ERROR_KIND.isNull, 0).otherwise(1), jobs.UPDATED_AT.asc(), jobs.ID.asc())
            .limit(1)
            .fetchOne(jobs.ID)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun lockPending(
        jobId: Long,
        limits: MatchedBidEmailDatabaseLimits,
    ): MatchedBidEmailPendingJob? {
        setLimits(limits)
        // 다른 준비자의 행을 기다리지 않는다. 아직 SMTP를 시작하지 않아 Account 행 잠금은 여기서 요구하지 않는다.
        val row =
            dsl.fetchOne(
                """
                SELECT j.id,j.campaign_id,j.account_id,c.delivery_date
                FROM account_matched_bid_email_jobs j JOIN matched_bid_email_campaigns c ON c.id=j.campaign_id
                WHERE j.id=? AND j.status='PENDING' FOR UPDATE OF j SKIP LOCKED
                """.trimIndent(),
                jobId,
            ) ?: return null
        return MatchedBidEmailPendingJob(
            requireNotNull(row.get("id", Long::class.java)),
            requireNotNull(row.get("campaign_id", Long::class.java)),
            requireNotNull(row.get("account_id", Long::class.java)),
            MatchedBidEmailWindow(requireNotNull(row.get("delivery_date", LocalDate::class.java))),
        )
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun isEligible(accountId: Long): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from("accounts a")
                .join("account_matched_bid_email_settings s")
                .on("s.account_id=a.id")
                .where("a.id=? AND a.status='ACTIVE' AND a.deleted_at IS NULL AND s.enabled", accountId),
        )

    @Transactional(propagation = Propagation.MANDATORY)
    override fun complete(command: CompleteMatchedBidEmailPreparationCommand) {
        // 일부 추천이 발송 대상이 되지 않도록 전체 공고 카드를 먼저 기록한다.
        command.cards.forEach { card ->
            dsl.execute(
                "INSERT INTO account_matched_bid_email_items(job_id,bid_notice_id,notice_snapshot) VALUES (?,?,?::jsonb)",
                command.jobId,
                card.bidNoticeId,
                serializer.writeCard(card),
            )
        }
        val jobs = ACCOUNT_MATCHED_BID_EMAIL_JOBS
        val now = command.completedAt.atOffset(ZoneOffset.UTC)
        // 아직 준비 중인 작업의 조건·조회시각·상태를 함께 확정하며, 실패하면 앞서 기록한 카드도 같은 저장 구간에서 되돌린다.
        check(
            dsl
                .update(jobs)
                .set(jobs.STATUS, command.status.name)
                .set(jobs.FILTER_SNAPSHOT, command.filter?.let { JSONB.valueOf(serializer.writeFilter(it)) })
                .set(jobs.RECOMMENDATION_QUERIED_AT, command.queriedAt?.atOffset(ZoneOffset.UTC))
                .set(jobs.UPDATED_AT, now)
                .set(jobs.COMPLETED_AT, if (command.status == MatchedBidEmailJobStatus.READY) null else now)
                .setNull(jobs.ERROR_KIND)
                .where(jobs.ID.eq(command.jobId))
                .and(jobs.STATUS.eq("PENDING"))
                .execute() == 1,
        ) {
            "추천 준비 작업 상태가 변경되었습니다."
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun recordFailure(
        jobId: Long,
        failedAt: Instant,
        limits: MatchedBidEmailDatabaseLimits,
    ): Boolean {
        // 앞선 계정 준비는 이미 rollback됐다. 별도 저장에서도 새로 한도를 설정해 다른 준비자의 잠금을 무한 기다리지 않는다.
        setLimits(limits)
        return dsl.execute(
            """
            UPDATE account_matched_bid_email_jobs SET error_kind='PREPARATION_FAILED',updated_at=GREATEST(updated_at,?::timestamptz)
            WHERE id=? AND status='PENDING'
            """.trimIndent(),
            failedAt.atOffset(ZoneOffset.UTC),
            jobId,
        ) == 1
    }

    /** connection 기본값에 의존하지 않고 각 독립 transaction의 조회·잠금 대기를 제한한다. */
    private fun setLimits(limits: MatchedBidEmailDatabaseLimits) {
        dsl.fetch(
            "SELECT set_config('statement_timeout', ?, true), set_config('lock_timeout', ?, true)",
            "${limits.statementTimeout.toMillis()}ms",
            "${limits.lockTimeout.toMillis()}ms",
        )
    }
}
