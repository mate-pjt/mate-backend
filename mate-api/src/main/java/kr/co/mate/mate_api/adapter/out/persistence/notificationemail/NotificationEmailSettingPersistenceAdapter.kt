package kr.co.mate.mate_api.adapter.out.persistence.notificationemail

import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailSettingPort
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailSettingRecord
import kr.co.mate.mate_api.application.port.out.notificationemail.UpsertNotificationEmailSettingCommand
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.notificationemail.NotificationEmailRecipientType
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountNotificationEmailSettingsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_NOTIFICATION_EMAIL_SETTINGS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 계정별 인증 대체 이메일과 선택 수신처를 jOOQ 단건 조회·upsert로 저장한다. */
@Repository
class NotificationEmailSettingPersistenceAdapter(
    private val dsl: DSLContext,
) : NotificationEmailSettingPort {
    /** 계정에 설정 행이 있을 때만 application read model로 반환한다. */
    override fun findByAccountId(accountId: Long): NotificationEmailSettingRecord? =
        dsl
            .selectFrom(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS)
            .where(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.ACCOUNT_ID.eq(accountId))
            .fetchOne()
            ?.toRecord()

    /** 최초 설정은 생성하고 기존 설정은 createdAt과 저장된 대체 이메일을 보존하며 선택값을 갱신한다. */
    override fun upsert(command: UpsertNotificationEmailSettingCommand): NotificationEmailSettingRecord =
        dsl
            .insertInto(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS)
            .set(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.ACCOUNT_ID, command.accountId)
            .set(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.ALTERNATE_EMAIL, command.alternateEmail?.value)
            .set(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.RECIPIENT_TYPE, command.recipientType.name)
            .set(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.CREATED_AT, command.now)
            .set(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.UPDATED_AT, command.now)
            .onConflict(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.ACCOUNT_ID)
            .doUpdate()
            .set(
                ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.ALTERNATE_EMAIL,
                DSL.coalesce(
                    DSL.`val`(command.alternateEmail?.value, ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.ALTERNATE_EMAIL.dataType),
                    ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.ALTERNATE_EMAIL,
                ),
            ).set(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.RECIPIENT_TYPE, command.recipientType.name)
            .set(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.UPDATED_AT, command.now)
            .returning()
            .fetchOne()
            ?.toRecord()
            ?: persistenceError("알림 이메일 설정 저장 결과를 반환받지 못했습니다.")

    /** DB CHECK가 보장한 수신처 이름과 이메일을 application read model로 복원한다. */
    private fun AccountNotificationEmailSettingsRecord.toRecord(): NotificationEmailSettingRecord =
        NotificationEmailSettingRecord(
            accountId = required(accountId, "알림 이메일 설정 계정 ID가 없습니다."),
            alternateEmail = alternateEmail?.let(Email::of),
            recipientType = required(recipientType, "알림 이메일 수신처 종류가 없습니다.").toRecipientType(),
            createdAt = required(createdAt, "알림 이메일 설정 생성 시각이 없습니다."),
            updatedAt = required(updatedAt, "알림 이메일 설정 수정 시각이 없습니다."),
        )

    /** 알 수 없는 DB 수신처 문자열을 내부 오류로 격리한다. */
    private fun String.toRecipientType(): NotificationEmailRecipientType =
        runCatching { NotificationEmailRecipientType.valueOf(this) }
            .getOrElse { persistenceError("알림 이메일 수신처 저장값이 올바르지 않습니다.") }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
