package kr.co.mate.mate_api.adapter.out.persistence.notificationemail

import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationChallengePort
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationChallengeRecord
import kr.co.mate.mate_api.application.port.out.notificationemail.ReplaceNotificationEmailVerificationChallengeCommand
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.generated.jooq.tables.records.NotificationEmailVerificationChallengesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** 계정별 최신 인증 요청 한 건의 잠금·교체·실패 횟수·삭제를 jOOQ로 수행한다. */
@Repository
class NotificationEmailVerificationChallengePersistenceAdapter(
    private val dsl: DSLContext,
) : NotificationEmailVerificationChallengePort {
    override fun findByIdForUpdate(verificationId: UUID): NotificationEmailVerificationChallengeRecord? =
        dsl
            .selectFrom(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES)
            .where(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.ID.eq(verificationId))
            .forUpdate()
            .fetchOne()
            ?.toRecord()

    override fun findByAccountIdForUpdate(accountId: Long): NotificationEmailVerificationChallengeRecord? =
        dsl
            .selectFrom(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES)
            .where(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.ACCOUNT_ID.eq(accountId))
            .forUpdate()
            .fetchOne()
            ?.toRecord()

    /** 계정 UNIQUE 충돌 시 새 요청의 모든 값으로 교체해 이전 코드를 즉시 무효화한다. */
    override fun replace(command: ReplaceNotificationEmailVerificationChallengeCommand): NotificationEmailVerificationChallengeRecord =
        dsl
            .insertInto(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.ID, command.id)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.ACCOUNT_ID, command.accountId)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.TARGET_EMAIL, command.targetEmail.value)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.CODE_DIGEST, command.codeDigest)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.FAILED_ATTEMPT_COUNT, 0)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.REQUESTED_AT, command.requestedAt)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.EXPIRES_AT, command.expiresAt)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.UPDATED_AT, command.requestedAt)
            .onConflict(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.ACCOUNT_ID)
            .doUpdate()
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.ID, command.id)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.TARGET_EMAIL, command.targetEmail.value)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.CODE_DIGEST, command.codeDigest)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.FAILED_ATTEMPT_COUNT, 0)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.REQUESTED_AT, command.requestedAt)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.EXPIRES_AT, command.expiresAt)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.UPDATED_AT, command.requestedAt)
            .returning()
            .fetchOne()
            ?.toRecord()
            ?: persistenceError("알림 이메일 인증 요청 저장 결과를 반환받지 못했습니다.")

    override fun updateFailedAttemptCount(
        verificationId: UUID,
        expectedFailedAttemptCount: Int,
        nextFailedAttemptCount: Int,
        updatedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.FAILED_ATTEMPT_COUNT, nextFailedAttemptCount)
            .set(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.UPDATED_AT, updatedAt)
            .where(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.ID.eq(verificationId))
            .and(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.FAILED_ATTEMPT_COUNT.eq(expectedFailedAttemptCount))
            .execute() == 1

    override fun deleteById(
        verificationId: UUID,
        accountId: Long,
    ): Boolean =
        dsl
            .deleteFrom(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES)
            .where(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.ID.eq(verificationId))
            .and(NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES.ACCOUNT_ID.eq(accountId))
            .execute() == 1

    private fun NotificationEmailVerificationChallengesRecord.toRecord(): NotificationEmailVerificationChallengeRecord =
        NotificationEmailVerificationChallengeRecord(
            id = required(id, "알림 이메일 인증 요청 ID가 없습니다."),
            accountId = required(accountId, "알림 이메일 인증 요청 계정 ID가 없습니다."),
            targetEmail = Email.of(targetEmail),
            codeDigest = required(codeDigest, "알림 이메일 인증 digest가 없습니다."),
            failedAttemptCount = required(failedAttemptCount, "알림 이메일 인증 실패 횟수가 없습니다."),
            requestedAt = required(requestedAt, "알림 이메일 인증 요청 시각이 없습니다."),
            expiresAt = required(expiresAt, "알림 이메일 인증 만료 시각이 없습니다."),
            updatedAt = required(updatedAt, "알림 이메일 인증 수정 시각이 없습니다."),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
