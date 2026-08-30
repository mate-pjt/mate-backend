package kr.co.mate.mate_api.application.port.out.notificationemail

import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.notificationemail.NotificationEmailRecipientType
import java.time.OffsetDateTime

/** 계정별로 인증된 대체 이메일과 현재 공고 알림 수신처를 저장하고 조회한다. */
interface NotificationEmailSettingPort {
    /** 설정이 아직 없는 계정은 null을 반환해 application이 가입 이메일 기본값을 적용하게 한다. */
    fun findByAccountId(accountId: Long): NotificationEmailSettingRecord?

    /** 기존 대체 이메일 보관 여부와 선택 수신처를 한 행으로 생성하거나 갱신한다. */
    fun upsert(command: UpsertNotificationEmailSettingCommand): NotificationEmailSettingRecord
}

/** DB에서 읽은 계정별 알림 이메일 설정을 application 계층에 전달한다. */
data class NotificationEmailSettingRecord(
    val accountId: Long,
    val alternateEmail: Email?,
    val recipientType: NotificationEmailRecipientType,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    override fun toString(): String =
        "NotificationEmailSettingRecord(accountId=$accountId, recipientType=$recipientType, emails=[REDACTED], " +
            "createdAt=$createdAt, updatedAt=$updatedAt)"
}

/** 인증 완료 또는 수신처 전환 결과를 계정별 설정에 원자적으로 반영한다. */
data class UpsertNotificationEmailSettingCommand(
    val accountId: Long,
    val alternateEmail: Email?,
    val recipientType: NotificationEmailRecipientType,
    val now: OffsetDateTime,
) {
    override fun toString(): String =
        "UpsertNotificationEmailSettingCommand(accountId=$accountId, recipientType=$recipientType, alternateEmail=[REDACTED], now=$now)"
}
