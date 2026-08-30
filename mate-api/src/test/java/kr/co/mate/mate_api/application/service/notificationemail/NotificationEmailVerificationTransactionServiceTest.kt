package kr.co.mate.mate_api.application.service.notificationemail

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.notificationemail.GeneratedNotificationEmailVerificationCode
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailSettingPort
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailSettingRecord
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationChallengePort
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationChallengeRecord
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationSecretPort
import kr.co.mate.mate_api.application.port.out.notificationemail.ReplaceNotificationEmailVerificationChallengeCommand
import kr.co.mate.mate_api.application.port.out.notificationemail.UpsertNotificationEmailSettingCommand
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.notificationemail.NotificationEmailRecipientType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NotificationEmailErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

class NotificationEmailVerificationTransactionServiceTest {
    private val accounts = mock(AccountPort::class.java)
    private val challenges = mock(NotificationEmailVerificationChallengePort::class.java)
    private val settings = mock(NotificationEmailSettingPort::class.java)
    private val secrets = mock(NotificationEmailVerificationSecretPort::class.java)
    private val service = NotificationEmailVerificationTransactionService(accounts, challenges, settings, secrets, CLOCK)

    @BeforeEach
    fun setUp() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
    }

    @Test
    fun `start는 account를 먼저 잠그고 공통 cooldown 뒤 최신 challenge를 교체한다`() {
        val previous = challenge(requestedAt = NOW.minusSeconds(61))
        `when`(challenges.findByAccountIdForUpdate(ACCOUNT_ID)).thenReturn(previous)
        stubGeneratedChallenge()

        val prepared = service.prepareStart(ACCOUNT_ID, TARGET_EMAIL)

        assertThat(prepared.targetEmail).isEqualTo(TARGET_EMAIL)
        assertThat(prepared.expiresAt).isEqualTo(NOW.plusMinutes(3))
        assertThat(prepared.resendAvailableAt).isEqualTo(NOW.plusSeconds(60))
        inOrder(accounts, challenges).also { order ->
            order.verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            order.verify(challenges).findByAccountIdForUpdate(ACCOUNT_ID)
            order.verify(challenges).replace(anyReplaceCommand())
        }
    }

    @Test
    fun `challenge 교체 command는 식별 시각만 보이고 이메일과 digest를 숨긴다`() {
        val command =
            ReplaceNotificationEmailVerificationChallengeCommand(
                VERIFICATION_ID,
                ACCOUNT_ID,
                TARGET_EMAIL,
                DIGEST,
                NOW,
                NOW.plusMinutes(3),
            )

        assertThat(command.toString())
            .contains("id=$VERIFICATION_ID", "accountId=$ACCOUNT_ID", "requestedAt=$NOW")
            .doesNotContain(TARGET_EMAIL.value, DIGEST)
    }

    @Test
    fun `start 반복도 최신 challenge의 60초 cooldown을 우회하지 못한다`() {
        `when`(challenges.findByAccountIdForUpdate(ACCOUNT_ID)).thenReturn(challenge(requestedAt = NOW.minusSeconds(10)))

        val error = assertThrows<MateException> { service.prepareStart(ACCOUNT_ID, TARGET_EMAIL) }

        assertThat(error.errorCode).isEqualTo(NotificationEmailErrorCode.VERIFICATION_RESEND_TOO_SOON)
        assertThat(error.retryAfterSeconds).isEqualTo(50)
        verify(secrets, never()).generate(any(UUID::class.java) ?: VERIFICATION_ID, any(Email::class.java) ?: TARGET_EMAIL)
        verify(challenges, never()).replace(anyReplaceCommand())
    }

    @Test
    fun `가입 이메일과 같은 대체 이메일은 challenge 조회 전에 거부한다`() {
        val error = assertThrows<MateException> { service.prepareStart(ACCOUNT_ID, SIGNUP_EMAIL) }

        assertThat(error.errorCode).isEqualTo(NotificationEmailErrorCode.ALTERNATE_EMAIL_SAME_AS_SIGNUP)
        verify(challenges, never()).findByAccountIdForUpdate(ACCOUNT_ID)
    }

    @Test
    fun `resend도 account 잠금과 동일 cooldown을 사용하고 새 ID로 이전 코드를 무효화한다`() {
        val current = challenge(requestedAt = NOW.minusSeconds(60))
        `when`(challenges.findByIdForUpdate(VERIFICATION_ID)).thenReturn(current)
        stubGeneratedChallenge()

        val prepared = service.prepareResend(ACCOUNT_ID, VERIFICATION_ID)

        assertThat(prepared.verificationId).isNotEqualTo(VERIFICATION_ID)
        inOrder(accounts, challenges).also { order ->
            order.verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            order.verify(challenges).findByIdForUpdate(VERIFICATION_ID)
            order.verify(challenges).replace(anyReplaceCommand())
        }
    }

    @Test
    fun `confirm 성공은 account 잠금 뒤 설정 교체와 challenge 삭제를 한 결과로 반환한다`() {
        val current = challenge()
        val saved =
            NotificationEmailSettingRecord(
                ACCOUNT_ID,
                TARGET_EMAIL,
                NotificationEmailRecipientType.ALTERNATE_EMAIL,
                NOW,
                NOW,
            )
        `when`(challenges.findByIdForUpdate(VERIFICATION_ID)).thenReturn(current)
        `when`(secrets.matches(VERIFICATION_ID, TARGET_EMAIL, CODE, DIGEST)).thenReturn(true)
        `when`(settings.upsert(anyUpsertCommand())).thenReturn(saved)
        `when`(challenges.deleteById(VERIFICATION_ID, ACCOUNT_ID)).thenReturn(true)

        val outcome = service.confirm(ACCOUNT_ID, VERIFICATION_ID, CODE)

        assertThat(outcome).isInstanceOf(NotificationEmailConfirmationOutcome.Verified::class.java)
        val result = (outcome as NotificationEmailConfirmationOutcome.Verified).setting
        assertThat(result.alternateEmail).isEqualTo(TARGET_EMAIL)
        assertThat(result.recipientEmail).isEqualTo(TARGET_EMAIL)
        inOrder(accounts, challenges, settings).also { order ->
            order.verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            order.verify(challenges).findByIdForUpdate(VERIFICATION_ID)
            order.verify(settings).upsert(anyUpsertCommand())
            order.verify(challenges).deleteById(VERIFICATION_ID, ACCOUNT_ID)
        }
    }

    @Test
    fun `만료는 challenge를 삭제하고 입력 한도에 닿은 요청은 잠근 채 유지한다`() {
        `when`(challenges.deleteById(VERIFICATION_ID, ACCOUNT_ID)).thenReturn(true)
        `when`(challenges.findByIdForUpdate(VERIFICATION_ID))
            .thenReturn(challenge(expiresAt = NOW))
            .thenReturn(challenge(failedAttemptCount = 5))

        val expired = service.confirm(ACCOUNT_ID, VERIFICATION_ID, CODE)
        val locked = service.confirm(ACCOUNT_ID, VERIFICATION_ID, "0000")

        assertThat(expired).isEqualTo(NotificationEmailConfirmationOutcome.Expired)
        assertThat(locked).isEqualTo(NotificationEmailConfirmationOutcome.AttemptsExceeded)
        verify(challenges).deleteById(VERIFICATION_ID, ACCOUNT_ID)
        verify(secrets, never()).matches(VERIFICATION_ID, TARGET_EMAIL, "0000", DIGEST)
        verify(settings, never()).upsert(anyUpsertCommand())
    }

    @Test
    fun `잠긴 최신 요청은 60초 동안 start와 resend를 막고 이후 발송에서 교체된다`() {
        val locked = challenge(requestedAt = NOW.minusSeconds(10), failedAttemptCount = 5)
        val available = challenge(requestedAt = NOW.minusSeconds(60), failedAttemptCount = 5)
        `when`(challenges.findByAccountIdForUpdate(ACCOUNT_ID)).thenReturn(locked, available)
        `when`(challenges.findByIdForUpdate(VERIFICATION_ID)).thenReturn(locked)
        stubGeneratedChallenge()

        val startError = assertThrows<MateException> { service.prepareStart(ACCOUNT_ID, TARGET_EMAIL) }
        val resendError = assertThrows<MateException> { service.prepareResend(ACCOUNT_ID, VERIFICATION_ID) }
        val replaced = service.prepareStart(ACCOUNT_ID, TARGET_EMAIL)

        assertThat(startError.errorCode).isEqualTo(NotificationEmailErrorCode.VERIFICATION_RESEND_TOO_SOON)
        assertThat(resendError.errorCode).isEqualTo(NotificationEmailErrorCode.VERIFICATION_RESEND_TOO_SOON)
        assertThat(replaced.verificationId).isNotEqualTo(VERIFICATION_ID)
        verify(challenges).replace(anyReplaceCommand())
    }

    @Test
    fun `네 번 오입력 뒤 올바른 다섯 번째 입력은 인증에 성공한다`() {
        val current = challenge(failedAttemptCount = 4)
        val saved =
            NotificationEmailSettingRecord(
                ACCOUNT_ID,
                TARGET_EMAIL,
                NotificationEmailRecipientType.ALTERNATE_EMAIL,
                NOW,
                NOW,
            )
        `when`(challenges.findByIdForUpdate(VERIFICATION_ID)).thenReturn(current)
        `when`(secrets.matches(VERIFICATION_ID, TARGET_EMAIL, CODE, DIGEST)).thenReturn(true)
        `when`(settings.upsert(anyUpsertCommand())).thenReturn(saved)
        `when`(challenges.deleteById(VERIFICATION_ID, ACCOUNT_ID)).thenReturn(true)

        val outcome = service.confirm(ACCOUNT_ID, VERIFICATION_ID, CODE)

        assertThat(outcome).isInstanceOf(NotificationEmailConfirmationOutcome.Verified::class.java)
    }

    @Test
    fun `다섯 번째 오입력은 count 5로 잠그고 이후 올바른 코드도 거부한다`() {
        `when`(challenges.findByIdForUpdate(VERIFICATION_ID))
            .thenReturn(challenge(failedAttemptCount = 4))
            .thenReturn(challenge(failedAttemptCount = 5))
        `when`(secrets.matches(VERIFICATION_ID, TARGET_EMAIL, "0000", DIGEST)).thenReturn(false)
        `when`(challenges.updateFailedAttemptCount(VERIFICATION_ID, 4, 5, NOW)).thenReturn(true)

        val fifthWrong = service.confirm(ACCOUNT_ID, VERIFICATION_ID, "0000")
        val lockedCorrect = service.confirm(ACCOUNT_ID, VERIFICATION_ID, CODE)

        assertThat(fifthWrong).isEqualTo(NotificationEmailConfirmationOutcome.AttemptsExceeded)
        assertThat(lockedCorrect).isEqualTo(NotificationEmailConfirmationOutcome.AttemptsExceeded)
        verify(challenges).updateFailedAttemptCount(VERIFICATION_ID, 4, 5, NOW)
        verify(secrets, times(1)).matches(VERIFICATION_ID, TARGET_EMAIL, "0000", DIGEST)
        verify(challenges, never()).deleteById(VERIFICATION_ID, ACCOUNT_ID)
    }

    @Test
    fun `네 번째까지의 오입력은 횟수를 올리고 challenge와 기존 설정을 유지한다`() {
        val current = challenge(failedAttemptCount = 3)
        `when`(challenges.findByIdForUpdate(VERIFICATION_ID)).thenReturn(current)
        `when`(secrets.matches(VERIFICATION_ID, TARGET_EMAIL, "0000", DIGEST)).thenReturn(false)
        `when`(challenges.updateFailedAttemptCount(VERIFICATION_ID, 3, 4, NOW)).thenReturn(true)

        val outcome = service.confirm(ACCOUNT_ID, VERIFICATION_ID, "0000")

        assertThat(outcome).isEqualTo(NotificationEmailConfirmationOutcome.Invalid)
        verify(challenges, never()).deleteById(VERIFICATION_ID, ACCOUNT_ID)
        verify(settings, never()).upsert(anyUpsertCommand())
    }

    private fun stubGeneratedChallenge() {
        `when`(secrets.generate(any(UUID::class.java) ?: VERIFICATION_ID, any(Email::class.java) ?: TARGET_EMAIL))
            .thenReturn(GeneratedNotificationEmailVerificationCode(CODE, DIGEST))
        `when`(challenges.replace(anyReplaceCommand()))
            .thenAnswer { invocation ->
                val command = invocation.getArgument<ReplaceNotificationEmailVerificationChallengeCommand>(0)
                challenge(
                    id = command.id,
                    requestedAt = command.requestedAt,
                    expiresAt = command.expiresAt,
                )
            }
    }

    private fun anyReplaceCommand(): ReplaceNotificationEmailVerificationChallengeCommand =
        any(ReplaceNotificationEmailVerificationChallengeCommand::class.java)
            ?: ReplaceNotificationEmailVerificationChallengeCommand(
                VERIFICATION_ID,
                ACCOUNT_ID,
                TARGET_EMAIL,
                DIGEST,
                NOW,
                NOW.plusMinutes(3),
            )

    private fun anyUpsertCommand(): UpsertNotificationEmailSettingCommand =
        any(UpsertNotificationEmailSettingCommand::class.java)
            ?: UpsertNotificationEmailSettingCommand(
                ACCOUNT_ID,
                TARGET_EMAIL,
                NotificationEmailRecipientType.ALTERNATE_EMAIL,
                NOW,
            )

    private fun account() =
        AccountRecord(
            id = ACCOUNT_ID,
            email = SIGNUP_EMAIL,
            name = "사용자",
            mobilePhone = null,
            profileImageUrl = null,
            emailVerifiedAt = NOW.minusDays(1),
            twoFactorEnabled = false,
            status = AccountStatus.ACTIVE,
            createdAt = NOW.minusDays(1),
            updatedAt = NOW.minusDays(1),
            deletedAt = null,
        )

    private fun challenge(
        id: UUID = VERIFICATION_ID,
        requestedAt: OffsetDateTime = NOW.minusSeconds(60),
        expiresAt: OffsetDateTime = NOW.plusMinutes(2),
        failedAttemptCount: Int = 0,
    ) = NotificationEmailVerificationChallengeRecord(
        id,
        ACCOUNT_ID,
        TARGET_EMAIL,
        DIGEST,
        failedAttemptCount,
        requestedAt,
        expiresAt,
        requestedAt,
    )

    private companion object {
        const val ACCOUNT_ID = 172L
        const val CODE = "0172"
        const val DIGEST = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-30T15:00:00+09:00")
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), NOW.offset)
        val VERIFICATION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000172")
        val SIGNUP_EMAIL: Email = Email.of("signup@example.com")
        val TARGET_EMAIL: Email = Email.of("alternate@example.com")
    }
}
