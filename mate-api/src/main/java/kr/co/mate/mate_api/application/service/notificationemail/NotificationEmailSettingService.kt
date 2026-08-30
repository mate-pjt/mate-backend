package kr.co.mate.mate_api.application.service.notificationemail

import kr.co.mate.mate_api.application.port.input.notificationemail.ChangeNotificationEmailRecipientCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.ChangeNotificationEmailRecipientUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.GetNotificationEmailSettingCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.GetNotificationEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.NotificationEmailSettingResult
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailSettingPort
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailSettingRecord
import kr.co.mate.mate_api.application.port.out.notificationemail.UpsertNotificationEmailSettingCommand
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.notificationemail.NotificationEmailRecipientType
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NotificationEmailErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 가입 이메일 snapshot과 인증된 대체 이메일을 조합해 본인의 현재 알림 수신처를 조회·전환한다. */
@Service
@Transactional(readOnly = true)
class NotificationEmailSettingService(
    private val accounts: AccountPort,
    private val settings: NotificationEmailSettingPort,
    private val clock: Clock,
) : GetNotificationEmailSettingUseCase,
    ChangeNotificationEmailRecipientUseCase {
    /** 저장 설정이 없는 ACTIVE 계정에는 가입 당시 이메일을 기본 수신처로 계산한다. */
    override fun get(command: GetNotificationEmailSettingCommand): NotificationEmailSettingResult {
        val account = requireActiveAccount(accounts.findById(command.accountId))
        return result(account.email, settings.findByAccountId(account.id))
    }

    /** Account 행을 공통 잠금으로 잡은 뒤 최신 대체 이메일을 보존하며 선택 수신처만 변경한다. */
    @Transactional
    override fun change(command: ChangeNotificationEmailRecipientCommand): NotificationEmailSettingResult {
        // 인증 완료와 같은 Account 잠금을 먼저 사용해 늦은 PATCH가 새 대체 이메일을 덮지 못하게 한다.
        val account = requireActiveAccount(accounts.findByIdForUpdate(command.accountId))
        val current = settings.findByAccountId(account.id)
        val alternateEmail = current?.alternateEmail
        if (command.recipientType == NotificationEmailRecipientType.ALTERNATE_EMAIL && alternateEmail == null) {
            throw MateException(NotificationEmailErrorCode.ALTERNATE_EMAIL_REQUIRED)
        }

        val saved =
            settings.upsert(
                UpsertNotificationEmailSettingCommand(
                    accountId = account.id,
                    alternateEmail = alternateEmail,
                    recipientType = command.recipientType,
                    now = OffsetDateTime.now(clock),
                ),
            )
        return result(account.email, saved)
    }

    /** 없는 계정과 비활성 계정을 설정 persistence 전에 일관된 공개 오류로 거부한다. */
    private fun requireActiveAccount(account: AccountRecord?): AccountRecord {
        val found = account ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (found.status != AccountStatus.ACTIVE || found.deletedAt != null) {
            throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        }
        return found
    }

    /** 저장 설정이 없으면 가입 이메일 기본값을 적용하고 선택 종류가 가리키는 실제 주소를 계산한다. */
    private fun result(
        signupEmail: Email,
        setting: NotificationEmailSettingRecord?,
    ): NotificationEmailSettingResult {
        val recipientType = setting?.recipientType ?: NotificationEmailRecipientType.SIGNUP_EMAIL
        val recipientEmail =
            when (recipientType) {
                NotificationEmailRecipientType.SIGNUP_EMAIL -> signupEmail
                NotificationEmailRecipientType.ALTERNATE_EMAIL ->
                    setting?.alternateEmail ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
        return NotificationEmailSettingResult(signupEmail, setting?.alternateEmail, recipientType, recipientEmail)
    }
}
