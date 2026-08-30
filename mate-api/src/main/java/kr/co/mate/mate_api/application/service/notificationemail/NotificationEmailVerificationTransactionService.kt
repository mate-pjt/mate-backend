package kr.co.mate.mate_api.application.service.notificationemail

import kr.co.mate.mate_api.application.port.input.notificationemail.NotificationEmailSettingResult
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailSettingPort
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationChallengePort
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationChallengeRecord
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationSecretPort
import kr.co.mate.mate_api.application.port.out.notificationemail.ReplaceNotificationEmailVerificationChallengeCommand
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
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** 대체 이메일 인증의 최신 요청·실패 횟수·설정 교체를 짧은 DB transaction으로 확정한다. */
@Service
class NotificationEmailVerificationTransactionService(
    private val accounts: AccountPort,
    private val challenges: NotificationEmailVerificationChallengePort,
    private val settings: NotificationEmailSettingPort,
    private val secrets: NotificationEmailVerificationSecretPort,
    private val clock: Clock,
) {
    private val codeValidity: Duration = Duration.ofMinutes(3)
    private val resendDelay: Duration = Duration.ofSeconds(60)

    /** 계정의 모든 발송 경로가 공유하는 cooldown을 확인하고 새 최신 요청을 저장한다. */
    @Transactional
    fun prepareStart(
        accountId: Long,
        targetEmail: Email,
    ): PreparedNotificationEmailVerification {
        val account = lockActiveAccount(accountId)
        if (targetEmail == account.email) {
            throw MateException(NotificationEmailErrorCode.ALTERNATE_EMAIL_SAME_AS_SIGNUP)
        }
        val now = OffsetDateTime.now(clock)
        enforceCooldown(challenges.findByAccountIdForUpdate(account.id), now)
        return replaceChallenge(account.id, targetEmail, now)
    }

    /** 기존 대상 이메일은 유지하되 새 ID·코드로 challenge를 교체해 이전 코드를 무효화한다. */
    @Transactional
    fun prepareResend(
        accountId: Long,
        verificationId: UUID,
    ): PreparedNotificationEmailVerification {
        lockActiveAccount(accountId)
        val current = requireOwned(challenges.findByIdForUpdate(verificationId), accountId)
        val now = OffsetDateTime.now(clock)
        enforceCooldown(current, now)
        return replaceChallenge(accountId, current.targetEmail, now)
    }

    /** 만료·오입력은 상태를 commit할 결과로 반환하고 성공할 때만 수신 설정을 함께 교체한다. */
    @Transactional
    fun confirm(
        accountId: Long,
        verificationId: UUID,
        submittedCode: String,
    ): NotificationEmailConfirmationOutcome {
        val account = lockActiveAccount(accountId)
        val current = requireOwned(challenges.findByIdForUpdate(verificationId), account.id)
        val now = OffsetDateTime.now(clock)
        if (current.expiresAt <= now) {
            deleteExpected(current)
            return NotificationEmailConfirmationOutcome.Expired
        }
        if (current.failedAttemptCount >= MAX_FAILED_ATTEMPTS) {
            return NotificationEmailConfirmationOutcome.AttemptsExceeded
        }
        if (!secrets.matches(current.id, current.targetEmail, submittedCode, current.codeDigest)) {
            return recordFailedAttempt(current, now)
        }

        val saved =
            settings.upsert(
                UpsertNotificationEmailSettingCommand(
                    accountId = account.id,
                    alternateEmail = current.targetEmail,
                    recipientType = NotificationEmailRecipientType.ALTERNATE_EMAIL,
                    now = now,
                ),
            )
        deleteExpected(current)
        return NotificationEmailConfirmationOutcome.Verified(
            NotificationEmailSettingResult(
                signupEmail = account.email,
                alternateEmail = saved.alternateEmail,
                recipientType = saved.recipientType,
                recipientEmail = current.targetEmail,
            ),
        )
    }

    /** 메일 발송에 실패한 요청만 지우며 이후 생성된 더 최신 요청은 보존한다. */
    @Transactional
    fun discardUndelivered(
        accountId: Long,
        verificationId: UUID,
    ) {
        challenges.deleteById(verificationId, accountId)
    }

    /** Account 행을 인증·설정 변경의 공통 첫 잠금으로 사용해 계정 단위 변경 순서를 고정한다. */
    private fun lockActiveAccount(accountId: Long): AccountRecord {
        val account = accounts.findByIdForUpdate(accountId) ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (account.status != AccountStatus.ACTIVE || account.deletedAt != null) {
            throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        }
        return account
    }

    private fun requireOwned(
        challenge: NotificationEmailVerificationChallengeRecord?,
        accountId: Long,
    ): NotificationEmailVerificationChallengeRecord =
        challenge?.takeIf { it.accountId == accountId }
            ?: throw MateException(NotificationEmailErrorCode.VERIFICATION_INVALID)

    private fun enforceCooldown(
        current: NotificationEmailVerificationChallengeRecord?,
        now: OffsetDateTime,
    ) {
        val availableAt = current?.requestedAt?.plus(resendDelay) ?: return
        if (now < availableAt) {
            val remainingMillis = Duration.between(now, availableAt).toMillis()
            val retryAfterSeconds = ((remainingMillis + 999) / 1_000).coerceAtLeast(1)
            throw MateException(NotificationEmailErrorCode.VERIFICATION_RESEND_TOO_SOON, retryAfterSeconds)
        }
    }

    /** 원문 코드는 메일 계층까지만 전달하고 persistence에는 challenge에 묶인 digest만 저장한다. */
    private fun replaceChallenge(
        accountId: Long,
        targetEmail: Email,
        now: OffsetDateTime,
    ): PreparedNotificationEmailVerification {
        val verificationId = UUID.randomUUID()
        val generated = secrets.generate(verificationId, targetEmail)
        val expiresAt = now.plus(codeValidity)
        val stored =
            challenges.replace(
                ReplaceNotificationEmailVerificationChallengeCommand(
                    id = verificationId,
                    accountId = accountId,
                    targetEmail = targetEmail,
                    codeDigest = generated.digest,
                    requestedAt = now,
                    expiresAt = expiresAt,
                ),
            )
        return PreparedNotificationEmailVerification(
            verificationId = stored.id,
            accountId = stored.accountId,
            targetEmail = stored.targetEmail,
            code = generated.value,
            expiresAt = stored.expiresAt,
            resendAvailableAt = stored.requestedAt.plus(resendDelay),
        )
    }

    /** 입력 한도에 닿은 요청은 60초 발송 제한을 유지하도록 삭제하지 않고 다음 발송에서 교체되게 한다. */
    private fun recordFailedAttempt(
        current: NotificationEmailVerificationChallengeRecord,
        now: OffsetDateTime,
    ): NotificationEmailConfirmationOutcome {
        val next = current.failedAttemptCount + 1
        if (!challenges.updateFailedAttemptCount(current.id, current.failedAttemptCount, next, now)) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "알림 이메일 인증 실패 횟수를 저장하지 못했습니다.")
        }
        return if (next >= MAX_FAILED_ATTEMPTS) {
            NotificationEmailConfirmationOutcome.AttemptsExceeded
        } else {
            NotificationEmailConfirmationOutcome.Invalid
        }
    }

    private fun deleteExpected(current: NotificationEmailVerificationChallengeRecord) {
        if (!challenges.deleteById(current.id, current.accountId)) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "알림 이메일 인증 요청을 삭제하지 못했습니다.")
        }
    }

    private companion object {
        const val MAX_FAILED_ATTEMPTS = 5
    }
}

/** transaction 밖에서 메일을 보낼 때만 원문 코드를 운반한다. */
class PreparedNotificationEmailVerification(
    val verificationId: UUID,
    val accountId: Long,
    val targetEmail: Email,
    val code: String,
    val expiresAt: OffsetDateTime,
    val resendAvailableAt: OffsetDateTime,
) {
    override fun toString(): String =
        "PreparedNotificationEmailVerification(verificationId=$verificationId, accountId=$accountId, secrets=[REDACTED], " +
            "expiresAt=$expiresAt, resendAvailableAt=$resendAvailableAt)"
}

sealed interface NotificationEmailConfirmationOutcome {
    data class Verified(
        val setting: NotificationEmailSettingResult,
    ) : NotificationEmailConfirmationOutcome

    data object Invalid : NotificationEmailConfirmationOutcome

    data object Expired : NotificationEmailConfirmationOutcome

    data object AttemptsExceeded : NotificationEmailConfirmationOutcome
}
