package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.application.port.out.auth.EmailVerificationPort
import kr.co.mate.mate_api.application.port.out.auth.command.EmailVerificationChallengeInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.EmailVerificationChallengeUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.EmailVerificationChallengeRecord
import kr.co.mate.mate_api.domain.auth.entity.EmailVerificationChallenge
import kr.co.mate.mate_api.domain.auth.enums.EmailVerificationChallengeStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.generated.jooq.tables.records.EmailVerificationChallengesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.EMAIL_VERIFICATION_CHALLENGES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** 이메일 인증 요청의 상태와 관련 시각을 jOOQ로 저장하고 상태 변경을 위한 잠금 조회를 제공한다. */
@Repository
class EmailVerificationPersistenceAdapter(
    private val dsl: DSLContext,
) : EmailVerificationPort {
    /** 신규 인증 요청의 상태별 필수값을 검증하고 DB에 저장된 결과를 반환한다. */
    override fun insert(command: EmailVerificationChallengeInsertCommand): EmailVerificationChallengeRecord {
        validate(command)
        return dsl
            .insertInto(EMAIL_VERIFICATION_CHALLENGES)
            .set(EMAIL_VERIFICATION_CHALLENGES.ID, command.id)
            .set(EMAIL_VERIFICATION_CHALLENGES.EMAIL, command.email.value)
            .set(EMAIL_VERIFICATION_CHALLENGES.CODE_DIGEST, command.codeDigest)
            .set(EMAIL_VERIFICATION_CHALLENGES.STATUS, command.status.name)
            .set(EMAIL_VERIFICATION_CHALLENGES.FAILED_ATTEMPT_COUNT, command.failedAttemptCount)
            .set(EMAIL_VERIFICATION_CHALLENGES.REQUESTED_AT, command.requestedAt)
            .set(EMAIL_VERIFICATION_CHALLENGES.SENT_AT, command.sentAt)
            .set(EMAIL_VERIFICATION_CHALLENGES.EXPIRES_AT, command.expiresAt)
            .set(EMAIL_VERIFICATION_CHALLENGES.COMPLETED_AT, command.completedAt)
            .set(EMAIL_VERIFICATION_CHALLENGES.CREATED_AT, command.createdAt)
            .set(EMAIL_VERIFICATION_CHALLENGES.UPDATED_AT, command.createdAt)
            .returning()
            .fetchOne()
            ?.toResult()
            ?: persistenceError("이메일 인증 challenge 저장 결과가 없습니다. id=${command.id}")
    }

    /** 상태를 변경하지 않는 사용처에서 이메일 인증 요청을 ID로 읽는다. */
    override fun findById(verificationId: UUID): EmailVerificationChallengeRecord? =
        dsl
            .selectFrom(EMAIL_VERIFICATION_CHALLENGES)
            .where(EMAIL_VERIFICATION_CHALLENGES.ID.eq(verificationId))
            .fetchOne()
            ?.toResult()

    /** 인증 요청의 상태 변경이 끝날 때까지 다른 변경을 막도록 대상 행을 잠가 읽는다. */
    override fun findByIdForUpdate(verificationId: UUID): EmailVerificationChallengeRecord? =
        dsl
            .selectFrom(EMAIL_VERIFICATION_CHALLENGES)
            .where(EMAIL_VERIFICATION_CHALLENGES.ID.eq(verificationId))
            .forUpdate()
            .fetchOne()
            ?.toResult()

    /** 같은 이메일에서 현재 확인 가능한 가장 최근 인증 요청을 일관된 정렬로 선택하고 잠근다. */
    override fun findLatestSentByEmailForUpdate(email: Email): EmailVerificationChallengeRecord? =
        dsl
            .selectFrom(EMAIL_VERIFICATION_CHALLENGES)
            .where(EMAIL_VERIFICATION_CHALLENGES.EMAIL.eq(email.value))
            .and(EMAIL_VERIFICATION_CHALLENGES.STATUS.eq(EmailVerificationChallengeStatus.SENT.name))
            .orderBy(EMAIL_VERIFICATION_CHALLENGES.REQUESTED_AT.desc(), EMAIL_VERIFICATION_CHALLENGES.ID.desc())
            .limit(1)
            .forUpdate()
            .fetchOne()
            ?.toResult()

    /** 같은 이메일에서 끝나지 않은 요청을 요청 시각과 ID 순서로 잠가 동시 발송 결과가 같은 순서로 처리되게 한다. */
    override fun findOpenByEmailForUpdate(email: Email): List<EmailVerificationChallengeRecord> =
        dsl
            .selectFrom(EMAIL_VERIFICATION_CHALLENGES)
            .where(EMAIL_VERIFICATION_CHALLENGES.EMAIL.eq(email.value))
            .and(
                EMAIL_VERIFICATION_CHALLENGES.STATUS.`in`(
                    EmailVerificationChallengeStatus.PENDING_SEND.name,
                    EmailVerificationChallengeStatus.SENT.name,
                ),
            ).orderBy(EMAIL_VERIFICATION_CHALLENGES.REQUESTED_AT, EMAIL_VERIFICATION_CHALLENGES.ID)
            .forUpdate()
            .fetch()
            .map { it.toResult() }

    /** 인증 요청의 상태와 관련 시각을 갱신하고 정확히 한 행이 변경됐는지 확인한다. */
    override fun update(command: EmailVerificationChallengeUpdateCommand): Boolean {
        val affected =
            dsl
                .update(EMAIL_VERIFICATION_CHALLENGES)
                .set(EMAIL_VERIFICATION_CHALLENGES.CODE_DIGEST, command.codeDigest)
                .set(EMAIL_VERIFICATION_CHALLENGES.STATUS, command.status.name)
                .set(EMAIL_VERIFICATION_CHALLENGES.FAILED_ATTEMPT_COUNT, command.failedAttemptCount)
                .set(EMAIL_VERIFICATION_CHALLENGES.SENT_AT, command.sentAt)
                .set(EMAIL_VERIFICATION_CHALLENGES.EXPIRES_AT, command.expiresAt)
                .set(EMAIL_VERIFICATION_CHALLENGES.COMPLETED_AT, command.completedAt)
                .set(EMAIL_VERIFICATION_CHALLENGES.UPDATED_AT, command.updatedAt)
                .where(EMAIL_VERIFICATION_CHALLENGES.ID.eq(command.id))
                .execute()
        return affected.toUpdateResult("이메일 인증 challenge", command.id)
    }

    /** DB 저장 전에 상태별 인증번호 검증값과 시각 조합이 올바른지 도메인 규칙으로 확인한다. */
    private fun validate(command: EmailVerificationChallengeInsertCommand) {
        EmailVerificationChallenge(
            email = command.email,
            codeDigest = command.codeDigest,
            status = command.status,
            failedAttemptCount = command.failedAttemptCount,
            requestedAt = command.requestedAt,
            sentAt = command.sentAt,
            expiresAt = command.expiresAt,
            completedAt = command.completedAt,
        )
    }

    /** DB 행의 필수값과 상태별 값 조합을 검증해 애플리케이션 조회 결과로 변환한다. */
    private fun EmailVerificationChallengesRecord.toResult(): EmailVerificationChallengeRecord {
        val challenge =
            EmailVerificationChallenge(
                email = Email.of(required(email, "이메일 인증 challenge 이메일이 없습니다.")),
                codeDigest = codeDigest,
                status = enumValue(required(status, "이메일 인증 challenge 상태가 없습니다.")),
                failedAttemptCount = required(failedAttemptCount, "이메일 인증 challenge 실패 횟수가 없습니다."),
                requestedAt = required(requestedAt, "이메일 인증 challenge 요청 시각이 없습니다."),
                sentAt = sentAt,
                expiresAt = expiresAt,
                completedAt = completedAt,
            )
        return EmailVerificationChallengeRecord(
            id = required(id, "이메일 인증 challenge ID가 없습니다."),
            email = challenge.email,
            codeDigest = challenge.codeDigest,
            status = challenge.status,
            failedAttemptCount = challenge.failedAttemptCount,
            requestedAt = challenge.requestedAt,
            sentAt = challenge.sentAt,
            expiresAt = challenge.expiresAt,
            completedAt = challenge.completedAt,
            createdAt = required(createdAt, "이메일 인증 challenge 생성 시각이 없습니다."),
            updatedAt = required(updatedAt, "이메일 인증 challenge 수정 시각이 없습니다."),
        )
    }

    /** 알 수 없는 DB enum 문자열을 내부 영속성 오류로 변환한다. */
    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        runCatching { enumValueOf<T>(value) }
            .getOrElse { persistenceError("저장된 enum 값이 올바르지 않습니다. value=$value", it) }

    /** 단일 행 update라는 adapter 계약을 검증한다. */
    private fun Int.toUpdateResult(
        target: String,
        id: UUID,
    ): Boolean =
        when (this) {
            0 -> false
            1 -> true
            else -> persistenceError("$target 수정이 둘 이상의 행에 적용됐습니다. id=$id, rows=$this")
        }

    /** nullable jOOQ 필드에서 DB가 보장해야 하는 필수값 누락을 감지한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** 손상된 영속 상태를 원인 예외를 보존하는 공통 내부 오류로 만든다. */
    private fun persistenceError(
        message: String,
        cause: Throwable? = null,
    ): Nothing {
        val exception = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
        cause?.let(exception::initCause)
        throw exception
    }
}
