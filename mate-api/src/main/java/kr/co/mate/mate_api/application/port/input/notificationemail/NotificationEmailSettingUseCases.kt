package kr.co.mate.mate_api.application.port.input.notificationemail

import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.notificationemail.NotificationEmailRecipientType

/** 로그인 계정의 현재 공고 알림 수신 이메일 설정을 조회한다. */
fun interface GetNotificationEmailSettingUseCase {
    /** 저장 설정이 없으면 가입 당시 이메일을 기본 수신처로 반환한다. */
    fun get(command: GetNotificationEmailSettingCommand): NotificationEmailSettingResult
}

/** 로그인 계정의 공고 알림 수신처를 가입 또는 인증된 대체 이메일로 전환한다. */
fun interface ChangeNotificationEmailRecipientUseCase {
    /** 인증된 대체 이메일은 보관하면서 선택 수신처만 변경한다. */
    fun change(command: ChangeNotificationEmailRecipientCommand): NotificationEmailSettingResult
}

/** 본인 알림 이메일 설정 조회에 필요한 인증 계정 ID다. */
data class GetNotificationEmailSettingCommand(
    val accountId: Long,
)

/** 본인 알림 이메일의 새 수신처 종류를 전달한다. */
data class ChangeNotificationEmailRecipientCommand(
    val accountId: Long,
    val recipientType: NotificationEmailRecipientType,
)

/** 가입 이메일 snapshot과 인증 대체 이메일, 실제 선택된 수신 주소를 함께 반환한다. */
data class NotificationEmailSettingResult(
    val signupEmail: Email,
    val alternateEmail: Email?,
    val recipientType: NotificationEmailRecipientType,
    val recipientEmail: Email,
) {
    override fun toString(): String = "NotificationEmailSettingResult(recipientType=$recipientType, emails=[REDACTED])"
}
