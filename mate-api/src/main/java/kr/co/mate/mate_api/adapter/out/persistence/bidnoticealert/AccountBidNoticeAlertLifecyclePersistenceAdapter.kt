package kr.co.mate.mate_api.adapter.out.persistence.bidnoticealert

import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertLifecyclePort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertReadQuery
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertRecord
import kr.co.mate.mate_api.application.port.out.bidnoticealert.DisableAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.DisableAccountBidNoticeAlertsCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.SaveAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountBidNoticeAlertsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BID_NOTICE_ALERTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 공고 알림 한 행의 재등록 경계와 soft-disable 이력을 저장한다. */
@Repository
class AccountBidNoticeAlertLifecyclePersistenceAdapter(
    private val dsl: DSLContext,
) : AccountBidNoticeAlertLifecyclePort {
    /**
     * 공고 행 잠금과 복합키 upsert로 동시 등록을 계정·공고당 한 행에 수렴시킨다.
     *
     * @param command 계정·공고 ID와 서버에서 확정한 등록 시작 시각
     * @return 확정된 등록 상태. 공고가 없거나 삭제됐으면 null이다.
     *
     * 활성 상태의 중복 등록은 시작 시각을 보존하고, 해제 후 재등록만 새로운 활성 주기를 시작한다.
     */
    override fun activate(command: SaveAccountBidNoticeAlertCommand): AccountBidNoticeAlertRecord? {
        val available =
            dsl
                .select(BID_NOTICES.ID)
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.eq(command.bidNoticeId))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne() != null
        if (!available) return null

        val registeredAt =
            DSL
                .case_()
                .`when`(ACCOUNT_BID_NOTICE_ALERTS.DISABLED_AT.isNotNull, command.registeredAt)
                .otherwise(ACCOUNT_BID_NOTICE_ALERTS.REGISTERED_AT)
        val updatedAt =
            DSL
                .case_()
                .`when`(ACCOUNT_BID_NOTICE_ALERTS.DISABLED_AT.isNotNull, command.registeredAt)
                .otherwise(ACCOUNT_BID_NOTICE_ALERTS.UPDATED_AT)

        return dsl
            .insertInto(ACCOUNT_BID_NOTICE_ALERTS)
            .set(ACCOUNT_BID_NOTICE_ALERTS.ACCOUNT_ID, command.accountId)
            .set(ACCOUNT_BID_NOTICE_ALERTS.BID_NOTICE_ID, command.bidNoticeId)
            .set(ACCOUNT_BID_NOTICE_ALERTS.REGISTERED_AT, command.registeredAt)
            .set(ACCOUNT_BID_NOTICE_ALERTS.CREATED_AT, command.registeredAt)
            .set(ACCOUNT_BID_NOTICE_ALERTS.UPDATED_AT, command.registeredAt)
            .onConflict(ACCOUNT_BID_NOTICE_ALERTS.ACCOUNT_ID, ACCOUNT_BID_NOTICE_ALERTS.BID_NOTICE_ID)
            .doUpdate()
            // 활성 상태의 중복 PUT은 시작 시각을 보존하고, 해제 뒤 PUT만 새 시각부터 유효하게 한다.
            .set(ACCOUNT_BID_NOTICE_ALERTS.REGISTERED_AT, registeredAt)
            .set(ACCOUNT_BID_NOTICE_ALERTS.DISABLED_AT, null as OffsetDateTime?)
            .set(ACCOUNT_BID_NOTICE_ALERTS.UPDATED_AT, updatedAt)
            .returning()
            .fetchOne()
            ?.toRecord(bidNoticeAvailable = true)
    }

    /**
     * 활성 행에 최초 해제 시각을 기록한다.
     *
     * @param command 계정·공고 ID와 서버에서 확정한 해제 시각
     * @return 해제 후 상태. 등록 행이 없으면 null이다.
     *
     * `disabled_at`이 비어 있는 행만 갱신하므로 동시·중복 해제가 최초 해제 경계를 바꾸지 않는다.
     */
    override fun deactivate(command: DisableAccountBidNoticeAlertCommand): AccountBidNoticeAlertRecord? {
        dsl
            .update(ACCOUNT_BID_NOTICE_ALERTS)
            .set(ACCOUNT_BID_NOTICE_ALERTS.DISABLED_AT, command.disabledAt)
            .set(ACCOUNT_BID_NOTICE_ALERTS.UPDATED_AT, command.disabledAt)
            .where(ACCOUNT_BID_NOTICE_ALERTS.ACCOUNT_ID.eq(command.accountId))
            .and(ACCOUNT_BID_NOTICE_ALERTS.BID_NOTICE_ID.eq(command.bidNoticeId))
            .and(ACCOUNT_BID_NOTICE_ALERTS.DISABLED_AT.isNull)
            .execute()
        return find(AccountBidNoticeAlertReadQuery(command.accountId, command.bidNoticeId))
    }

    /**
     * 계정의 켜진 알림 행을 한 번의 UPDATE로 끈다.
     *
     * `disabled_at`이 비어 있는 행만 갱신해 이미 꺼진 행의 최초 해제 시각을 보존하고, 공고 테이블과 조인하지 않아
     * 미공개·삭제 공고의 알림도 끈다. `updated_at`도 같은 해제 시각으로 맞춰 시각 순서 제약을 지킨다.
     * 반환값은 PostgreSQL이 실제로 갱신한 행 수다.
     */
    override fun deactivateAll(command: DisableAccountBidNoticeAlertsCommand): Int {
        val target = command.bidNoticeIds?.let { ACCOUNT_BID_NOTICE_ALERTS.BID_NOTICE_ID.`in`(it) } ?: DSL.noCondition()
        return dsl
            .update(ACCOUNT_BID_NOTICE_ALERTS)
            .set(ACCOUNT_BID_NOTICE_ALERTS.DISABLED_AT, command.disabledAt)
            .set(ACCOUNT_BID_NOTICE_ALERTS.UPDATED_AT, command.disabledAt)
            .where(ACCOUNT_BID_NOTICE_ALERTS.ACCOUNT_ID.eq(command.accountId))
            .and(ACCOUNT_BID_NOTICE_ALERTS.DISABLED_AT.isNull)
            .and(target)
            .execute()
    }

    /**
     * 계정 소유 범위에서 한 공고의 등록 상태를 조회한다.
     *
     * @param query 계정과 공고를 함께 지정한 조회 조건
     * @return 등록 행이 없으면 null, 등록 행이 있으면 현재 상태
     *
     * 삭제 공고의 등록 이력은 남기되 외부에 노출하는 현재 상태는 비활성으로 수렴시킨다.
     */
    override fun find(query: AccountBidNoticeAlertReadQuery): AccountBidNoticeAlertRecord? =
        dsl
            .select(ACCOUNT_BID_NOTICE_ALERTS.asterisk(), BID_NOTICES.ID, BID_NOTICES.DELETED_AT)
            .from(ACCOUNT_BID_NOTICE_ALERTS)
            .leftJoin(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(ACCOUNT_BID_NOTICE_ALERTS.BID_NOTICE_ID))
            .where(ACCOUNT_BID_NOTICE_ALERTS.ACCOUNT_ID.eq(query.accountId))
            .and(ACCOUNT_BID_NOTICE_ALERTS.BID_NOTICE_ID.eq(query.bidNoticeId))
            .fetchOne { row ->
                val alert = row.into(ACCOUNT_BID_NOTICE_ALERTS)
                alert.toRecord(row[BID_NOTICES.ID] != null && row[BID_NOTICES.DELETED_AT] == null)
            }

    /**
     * 저장 이력을 현재 상태로 변환한다.
     *
     * @param bidNoticeAvailable 원본 공고가 존재하고 삭제되지 않았는지 여부. false이면 이력을 유지한 채 비활성으로 반환한다.
     */
    private fun AccountBidNoticeAlertsRecord.toRecord(bidNoticeAvailable: Boolean) =
        AccountBidNoticeAlertRecord(
            bidNoticeId = requireNotNull(bidNoticeId),
            active = disabledAt == null && bidNoticeAvailable,
            registeredAt = requireNotNull(registeredAt),
        )
}
