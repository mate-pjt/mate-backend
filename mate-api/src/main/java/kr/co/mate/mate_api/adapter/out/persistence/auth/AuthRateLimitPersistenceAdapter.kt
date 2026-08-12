package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthRateLimitPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthRateLimitCounterInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AuthRateLimitCounterUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AuthRateLimitCounterRecord
import kr.co.mate.mate_api.domain.auth.entity.AuthRateLimitCounter
import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import kr.co.mate.mate_api.generated.jooq.tables.records.AuthRateLimitCountersRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.AUTH_RATE_LIMIT_COUNTERS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 인증 제한 counter를 복합 PK로 저장하고 transaction 잠금 조회한다. */
@Repository
class AuthRateLimitPersistenceAdapter(
    private val dsl: DSLContext,
) : AuthRateLimitPort {
    /** 동시 최초 요청에도 안전하도록 insert-on-conflict 뒤 같은 counter 행을 잠가 반환한다. */
    override fun findOrCreateForUpdate(command: AuthRateLimitCounterInsertCommand): AuthRateLimitCounterRecord {
        validate(command)
        dsl
            .insertInto(AUTH_RATE_LIMIT_COUNTERS)
            .set(AUTH_RATE_LIMIT_COUNTERS.SCOPE, command.scope.name)
            .set(AUTH_RATE_LIMIT_COUNTERS.SUBJECT_DIGEST, command.subjectDigest)
            .set(AUTH_RATE_LIMIT_COUNTERS.WINDOW_STARTED_AT, command.windowStartedAt)
            .set(AUTH_RATE_LIMIT_COUNTERS.EXPIRES_AT, command.expiresAt)
            .set(AUTH_RATE_LIMIT_COUNTERS.ATTEMPT_COUNT, command.attemptCount)
            .set(AUTH_RATE_LIMIT_COUNTERS.NEXT_ALLOWED_AT, command.nextAllowedAt)
            .set(AUTH_RATE_LIMIT_COUNTERS.UPDATED_AT, command.updatedAt)
            .onConflict(AUTH_RATE_LIMIT_COUNTERS.SCOPE, AUTH_RATE_LIMIT_COUNTERS.SUBJECT_DIGEST)
            .doNothing()
            .execute()
        return select(command.scope, command.subjectDigest, forUpdate = true)
            ?: persistenceError("인증 제한 counter 생성 또는 잠금 조회에 실패했습니다. scope=${command.scope}")
    }

    /** 진단과 검증 용도로 counter를 잠금 없이 조회한다. */
    override fun find(
        scope: AuthRateLimitScope,
        subjectDigest: String,
    ): AuthRateLimitCounterRecord? = select(scope, subjectDigest, forUpdate = false)

    /** 잠근 counter의 window·횟수·cooldown을 정확히 한 행에 반영한다. */
    override fun update(command: AuthRateLimitCounterUpdateCommand): Boolean {
        validate(command)
        val affected =
            dsl
                .update(AUTH_RATE_LIMIT_COUNTERS)
                .set(AUTH_RATE_LIMIT_COUNTERS.WINDOW_STARTED_AT, command.windowStartedAt)
                .set(AUTH_RATE_LIMIT_COUNTERS.EXPIRES_AT, command.expiresAt)
                .set(AUTH_RATE_LIMIT_COUNTERS.ATTEMPT_COUNT, command.attemptCount)
                .set(AUTH_RATE_LIMIT_COUNTERS.NEXT_ALLOWED_AT, command.nextAllowedAt)
                .set(AUTH_RATE_LIMIT_COUNTERS.UPDATED_AT, command.updatedAt)
                .where(AUTH_RATE_LIMIT_COUNTERS.SCOPE.eq(command.scope.name))
                .and(AUTH_RATE_LIMIT_COUNTERS.SUBJECT_DIGEST.eq(command.subjectDigest))
                .execute()
        return when (affected) {
            0 -> false
            1 -> true
            else -> persistenceError("인증 제한 counter 수정이 둘 이상의 행에 적용됐습니다. rows=$affected")
        }
    }

    /** 제한 종류와 익명화된 이메일·IP 조합으로 요청 횟수를 조회하고 필요하면 행을 잠근다. */
    private fun select(
        scope: AuthRateLimitScope,
        subjectDigest: String,
        forUpdate: Boolean,
    ): AuthRateLimitCounterRecord? {
        val query =
            dsl
                .selectFrom(AUTH_RATE_LIMIT_COUNTERS)
                .where(AUTH_RATE_LIMIT_COUNTERS.SCOPE.eq(scope.name))
                .and(AUTH_RATE_LIMIT_COUNTERS.SUBJECT_DIGEST.eq(subjectDigest))
        return if (forUpdate) query.forUpdate().fetchOne()?.toResult() else query.fetchOne()?.toResult()
    }

    /** 신규 counter command를 도메인 생성자로 검증한다. */
    private fun validate(command: AuthRateLimitCounterInsertCommand) {
        AuthRateLimitCounter(
            scope = command.scope,
            subjectDigest = command.subjectDigest,
            windowStartedAt = command.windowStartedAt,
            expiresAt = command.expiresAt,
            attemptCount = command.attemptCount,
            nextAllowedAt = command.nextAllowedAt,
        )
    }

    /** 갱신 counter command를 도메인 생성자로 검증한다. */
    private fun validate(command: AuthRateLimitCounterUpdateCommand) {
        AuthRateLimitCounter(
            scope = command.scope,
            subjectDigest = command.subjectDigest,
            windowStartedAt = command.windowStartedAt,
            expiresAt = command.expiresAt,
            attemptCount = command.attemptCount,
            nextAllowedAt = command.nextAllowedAt,
        )
    }

    /** DB 행의 필수값과 제한 종류를 검증해 요청 횟수 조회 결과로 변환한다. */
    private fun AuthRateLimitCountersRecord.toResult(): AuthRateLimitCounterRecord {
        val counter =
            AuthRateLimitCounter(
                scope = enumValue(required(scope, "인증 제한 scope가 없습니다.")),
                subjectDigest = required(subjectDigest, "인증 제한 subject digest가 없습니다."),
                windowStartedAt = required(windowStartedAt, "인증 제한 window 시작 시각이 없습니다."),
                expiresAt = required(expiresAt, "인증 제한 만료 시각이 없습니다."),
                attemptCount = required(attemptCount, "인증 제한 시도 횟수가 없습니다."),
                nextAllowedAt = nextAllowedAt,
            )
        return AuthRateLimitCounterRecord(
            scope = counter.scope,
            subjectDigest = counter.subjectDigest,
            windowStartedAt = counter.windowStartedAt,
            expiresAt = counter.expiresAt,
            attemptCount = counter.attemptCount,
            nextAllowedAt = counter.nextAllowedAt,
            updatedAt = required(updatedAt, "인증 제한 수정 시각이 없습니다."),
        )
    }

    /** 알 수 없는 DB enum 문자열을 내부 영속성 오류로 변환한다. */
    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        runCatching { enumValueOf<T>(value) }
            .getOrElse { persistenceError("저장된 enum 값이 올바르지 않습니다. value=$value", it) }

    /** nullable jOOQ 필드에서 DB가 보장해야 하는 필수값 누락을 감지한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** 손상되거나 예상과 다른 DB 결과를 공통 내부 오류로 만든다. */
    private fun persistenceError(
        message: String,
        cause: Throwable? = null,
    ): Nothing {
        val exception = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
        cause?.let(exception::initCause)
        throw exception
    }
}
