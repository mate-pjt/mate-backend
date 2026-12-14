package kr.co.mate.mate_api.adapter.out.persistence.notificationsetting

import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSetting
import kr.co.mate.mate_api.application.port.out.notificationsetting.NotificationSettingPort
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_NOTIFICATION_SETTINGS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** 계정별 현재 선택을 한 행에 저장한다. */
@Repository
class NotificationSettingPersistenceAdapter(
    private val dsl: DSLContext,
) : NotificationSettingPort {
    private val table = ACCOUNT_NOTIFICATION_SETTINGS

    override fun find(accountId: Long): NotificationSetting? =
        dsl
            .selectFrom(table)
            .where(table.ACCOUNT_ID.eq(accountId))
            .fetchOne { row ->
                NotificationSetting(
                    detailAlertsEnabled = requireNotNull(row.detailAlertsEnabled),
                    nightAlertsEnabled = requireNotNull(row.nightAlertsEnabled),
                    detailAlertsChangedAt = row.detailAlertsChangedAt?.withOffsetSameInstant(ZoneOffset.UTC),
                    nightAlertsChangedAt = row.nightAlertsChangedAt?.withOffsetSameInstant(ZoneOffset.UTC),
                )
            }

    override fun save(
        accountId: Long,
        setting: NotificationSetting,
        now: OffsetDateTime,
    ) {
        dsl
            .insertInto(table)
            .set(table.ACCOUNT_ID, accountId)
            .set(table.DETAIL_ALERTS_ENABLED, setting.detailAlertsEnabled)
            .set(table.NIGHT_ALERTS_ENABLED, setting.nightAlertsEnabled)
            .set(table.DETAIL_ALERTS_CHANGED_AT, setting.detailAlertsChangedAt)
            .set(table.NIGHT_ALERTS_CHANGED_AT, setting.nightAlertsChangedAt)
            .set(table.CREATED_AT, now)
            .set(table.UPDATED_AT, now)
            .onConflict(table.ACCOUNT_ID)
            .doUpdate()
            .set(table.DETAIL_ALERTS_ENABLED, setting.detailAlertsEnabled)
            .set(table.NIGHT_ALERTS_ENABLED, setting.nightAlertsEnabled)
            .set(table.DETAIL_ALERTS_CHANGED_AT, setting.detailAlertsChangedAt)
            .set(table.NIGHT_ALERTS_CHANGED_AT, setting.nightAlertsChangedAt)
            .set(table.UPDATED_AT, now)
            .execute()
    }
}
