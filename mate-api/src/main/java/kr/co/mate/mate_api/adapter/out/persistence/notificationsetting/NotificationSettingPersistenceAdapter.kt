package kr.co.mate.mate_api.adapter.out.persistence.notificationsetting

import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSetting
import kr.co.mate.mate_api.application.port.out.notificationsetting.NotificationSettingPort
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 계정별 현재 선택을 한 행에 저장한다. */
@Repository
class NotificationSettingPersistenceAdapter(
    private val dsl: DSLContext,
) : NotificationSettingPort {
    override fun find(accountId: Long): NotificationSetting? =
        dsl
            .fetchOne(
                "SELECT detail_alerts_enabled, night_alerts_enabled FROM account_notification_settings WHERE account_id = ?",
                accountId,
            )?.let { NotificationSetting(it.get(0, Boolean::class.java)!!, it.get(1, Boolean::class.java)!!) }

    override fun save(
        accountId: Long,
        setting: NotificationSetting,
        now: OffsetDateTime,
    ) {
        dsl.execute(
            """
            INSERT INTO account_notification_settings(account_id, detail_alerts_enabled, night_alerts_enabled, created_at, updated_at)
            VALUES (?, ?, ?, ?::timestamptz, ?::timestamptz) ON CONFLICT (account_id) DO UPDATE
            SET detail_alerts_enabled = EXCLUDED.detail_alerts_enabled,
                night_alerts_enabled = EXCLUDED.night_alerts_enabled, updated_at = EXCLUDED.updated_at
            """.trimIndent(),
            accountId,
            setting.detailAlertsEnabled,
            setting.nightAlertsEnabled,
            now,
            now,
        )
    }
}
