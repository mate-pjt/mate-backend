package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.application.port.out.matchedbidemail.CreateMatchedBidEmailCampaignCommand
import kr.co.mate.mate_api.application.port.out.matchedbidemail.EnumerateMatchedBidEmailAccountsCommand
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCampaign
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCampaignPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.ZoneOffset

/** 공개 기록의 짧은 테이블 잠금과 회차 unique로 후보 고정을, 회차 행 잠금으로 계정 작업 생성을 직렬화한다. */
@Repository
class MatchedBidEmailCampaignPersistenceAdapter(
    private val dsl: DSLContext,
) : MatchedBidEmailCampaignPort {
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    override fun find(
        window: MatchedBidEmailWindow,
        limits: MatchedBidEmailDatabaseLimits,
    ): MatchedBidEmailCampaign? {
        setLimits(limits)
        return findStored(window)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    override fun accountUpperBound(limits: MatchedBidEmailDatabaseLimits): Long {
        setLimits(limits)
        return requireNotNull(dsl.fetchOne("SELECT COALESCE(MAX(id), 0) FROM accounts")?.get(0, Long::class.java))
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun lockPublications(limits: MatchedBidEmailDatabaseLimits) {
        setLimits(limits)
        // 공개 writer가 시각을 읽은 뒤 commit하기 전에 후보가 복사되지 않도록 기다린다. 계정·공고 행은 잠그지 않는다.
        dsl.execute("LOCK TABLE bid_notice_user_publications IN SHARE MODE")
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun create(command: CreateMatchedBidEmailCampaignCommand): MatchedBidEmailCampaign {
        val inserted =
            dsl.fetchOne(
                """
                INSERT INTO matched_bid_email_campaigns(delivery_date,window_start,window_end,prepared_at,account_id_upper_bound)
                VALUES (?::date,?::timestamptz,?::timestamptz,?::timestamptz,?) ON CONFLICT(delivery_date) DO NOTHING RETURNING *
                """.trimIndent(),
                command.window.deliveryDate,
                command.window.start.atOffset(ZoneOffset.UTC),
                command.window.end.atOffset(ZoneOffset.UTC),
                command.preparedAt.atOffset(ZoneOffset.UTC),
                command.accountUpperBound,
            ) ?: return requireNotNull(findStored(command.window))
        val campaign = inserted.toCampaign()
        // 구간 range로 번호 후보를 좁힌 후 과거 공개 이력을 확인한다. 대표 차수 조회에도 끝 경계를 따로 둔다.
        // FK는 공개 행만 참조하므로 notice → publication 순서의 writer와 공고 행 잠금 순환을 만들지 않는다.
        // 차수의 CAST도 CASE로 보호해 SQL 실행 순서가 달라져도 비숫자 원문이 회차 전체를 실패시키지 않게 한다.
        dsl.execute(
            """
            INSERT INTO matched_bid_email_campaign_notices(campaign_id,bid_notice_id)
            WITH new_numbers AS (
                SELECT DISTINCT n.bid_ntce_no
                FROM bid_notice_user_publications p JOIN bid_notices n ON n.id=p.bid_notice_id
                WHERE p.first_available_at >= ?::timestamptz AND p.first_available_at < ?::timestamptz
                  AND NOT EXISTS (
                    SELECT 1 FROM bid_notices old_n JOIN bid_notice_user_publications old_p ON old_p.bid_notice_id=old_n.id
                    WHERE old_n.bid_ntce_no=n.bid_ntce_no AND old_p.first_available_at < ?::timestamptz
                  )
            ), representatives AS (
                SELECT DISTINCT ON(n.bid_ntce_no) n.id, n.deleted_at
                FROM new_numbers k JOIN bid_notices n ON n.bid_ntce_no=k.bid_ntce_no
                JOIN bid_notice_user_publications p ON p.bid_notice_id=n.id
                WHERE p.first_available_at < ?::timestamptz AND n.bid_ntce_ord ~ '^[0-9]+$'
                ORDER BY n.bid_ntce_no,
                    CASE WHEN n.bid_ntce_ord ~ '^[0-9]+$' THEN n.bid_ntce_ord::numeric END DESC,
                    n.notice_published_at DESC NULLS LAST, n.id DESC
            )
            SELECT ?, id FROM representatives WHERE deleted_at IS NULL
            """.trimIndent(),
            command.window.start.atOffset(ZoneOffset.UTC),
            command.window.end.atOffset(ZoneOffset.UTC),
            command.window.start.atOffset(ZoneOffset.UTC),
            command.window.end.atOffset(ZoneOffset.UTC),
            campaign.id,
        )
        return campaign
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun lockForEnumeration(
        campaignId: Long,
        limits: MatchedBidEmailDatabaseLimits,
    ): MatchedBidEmailCampaign? {
        setLimits(limits)
        return dsl.fetchOne("SELECT * FROM matched_bid_email_campaigns WHERE id=? FOR UPDATE", campaignId)?.toCampaign()
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun eligibleAccounts(
        campaign: MatchedBidEmailCampaign,
        limit: Int,
    ): List<Long> {
        require(limit > 0)
        return dsl
            .fetch(
                """
                SELECT a.id FROM accounts a JOIN account_matched_bid_email_settings s ON s.account_id=a.id
                WHERE a.id > ? AND a.id <= ? AND a.status='ACTIVE' AND a.deleted_at IS NULL AND s.enabled
                ORDER BY a.id LIMIT ?
                """.trimIndent(),
                campaign.accountCursor,
                campaign.accountUpperBound,
                limit,
            ).map { requireNotNull(it.get("id", Long::class.java)) }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun createPendingAndAdvance(command: EnumerateMatchedBidEmailAccountsCommand) {
        val ids = command.accountIds
        // 사용자 작업을 빠뜨리지 않도록 이번 계정들이 아직 생성하지 않은 범위 안에 순서대로 있는지 확인한다.
        require(
            ids == ids.distinct().sorted() && ids.all { it > command.campaign.accountCursor && it <= command.campaign.accountUpperBound },
        )
        val now = command.now.atOffset(ZoneOffset.UTC)
        // 처리 위치를 옮기기 전에 각 계정의 준비 작업부터 남긴다.
        ids.forEach { accountId ->
            dsl.execute(
                """
                INSERT INTO account_matched_bid_email_jobs(campaign_id,account_id,created_at,updated_at)
                VALUES (?,?,?::timestamptz,?::timestamptz) ON CONFLICT(campaign_id,account_id) DO NOTHING
                """.trimIndent(),
                command.campaign.id,
                accountId,
                now,
                now,
            )
        }
        // 작업 생성과 위치 진전을 같은 저장 구간에서 확정해, 실패 시 위치만 앞서가 계정을 건너뛰지 않게 한다.
        val cursor =
            if (command.enumerationCompleted) {
                command.campaign.accountUpperBound
            } else {
                ids.lastOrNull()
                    ?: command.campaign.accountCursor
            }
        check(
            dsl.execute(
                "UPDATE matched_bid_email_campaigns SET account_cursor=?, preparation_completed=? WHERE id=? AND account_cursor=?",
                cursor,
                command.enumerationCompleted,
                command.campaign.id,
                command.campaign.accountCursor,
            ) == 1,
        ) { "계정 작업 생성 위치가 변경되었습니다." }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun candidateIds(
        campaignId: Long,
        afterId: Long,
        limit: Int,
    ): Set<Long> {
        require(afterId >= 0 && limit > 0)
        return dsl
            .fetch(
                "SELECT bid_notice_id FROM matched_bid_email_campaign_notices WHERE campaign_id=? AND bid_notice_id>? ORDER BY bid_notice_id LIMIT ?",
                campaignId,
                afterId,
                limit,
            ).map { requireNotNull(it.get("bid_notice_id", Long::class.java)) }
            .toSet()
    }

    /** connection 풀의 다음 요청에 한도가 새지 않도록 현재 transaction에만 적용한다. 값은 SQL 식별자가 아닌 바인딩 값이다. */
    private fun setLimits(limits: MatchedBidEmailDatabaseLimits) {
        dsl.fetch(
            "SELECT set_config('statement_timeout', ?, true), set_config('lock_timeout', ?, true)",
            "${limits.statementTimeout.toMillis()}ms",
            "${limits.lockTimeout.toMillis()}ms",
        )
    }

    private fun Record.toCampaign(): MatchedBidEmailCampaign =
        MatchedBidEmailCampaign(
            requireNotNull(get("id", Long::class.java)),
            MatchedBidEmailWindow(requireNotNull(get("delivery_date", LocalDate::class.java))),
            requireNotNull(get("account_id_upper_bound", Long::class.java)),
            requireNotNull(get("account_cursor", Long::class.java)),
            requireNotNull(get("preparation_completed", Boolean::class.java)),
        )

    /** 이미 한도를 설정한 현재 저장 작업에서 읽는다. unique 충돌 뒤에도 새 transaction으로 옮기지 않는다. */
    private fun findStored(window: MatchedBidEmailWindow): MatchedBidEmailCampaign? =
        dsl.fetchOne("SELECT * FROM matched_bid_email_campaigns WHERE delivery_date = ?", window.deliveryDate)?.toCampaign()
}
