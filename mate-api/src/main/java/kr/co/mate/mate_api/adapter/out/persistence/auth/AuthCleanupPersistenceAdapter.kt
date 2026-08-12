package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthCleanupPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.EmailVerificationChallengeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_LOGIN_SESSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.AUTH_RATE_LIMIT_COUNTERS
import kr.co.mate.mate_api.generated.jooq.tables.references.EMAIL_VERIFICATION_CHALLENGES
import kr.co.mate.mate_api.generated.jooq.tables.references.SIGNUP_GRANTS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.util.UUID

/** 인증 테이블의 만료 전이와 retention 삭제를 잠금 대기 없는 bounded query로 수행한다. */
@Repository
class AuthCleanupPersistenceAdapter(
    private val dsl: DSLContext,
) : AuthCleanupPort {
    /** SMTP 결과가 끝내 확정되지 않은 오래된 발송 요청을 재사용 불가능한 SEND_FAILED로 끝낸다. */
    override fun failStalePending(command: AuthCleanupBatchCommand): Int {
        val ids =
            dsl
                .select(EMAIL_VERIFICATION_CHALLENGES.ID)
                .from(EMAIL_VERIFICATION_CHALLENGES)
                .where(EMAIL_VERIFICATION_CHALLENGES.STATUS.eq(EmailVerificationChallengeStatus.PENDING_SEND.name))
                .and(EMAIL_VERIFICATION_CHALLENGES.REQUESTED_AT.le(command.pendingSendCutoff))
                .orderBy(EMAIL_VERIFICATION_CHALLENGES.REQUESTED_AT, EMAIL_VERIFICATION_CHALLENGES.ID)
                .limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch(EMAIL_VERIFICATION_CHALLENGES.ID)
        if (ids.isEmpty()) return 0

        return dsl
            .update(EMAIL_VERIFICATION_CHALLENGES)
            .set(EMAIL_VERIFICATION_CHALLENGES.CODE_DIGEST, null as String?)
            .set(EMAIL_VERIFICATION_CHALLENGES.STATUS, EmailVerificationChallengeStatus.SEND_FAILED.name)
            .set(EMAIL_VERIFICATION_CHALLENGES.COMPLETED_AT, command.now)
            .set(EMAIL_VERIFICATION_CHALLENGES.UPDATED_AT, command.now)
            .where(EMAIL_VERIFICATION_CHALLENGES.ID.`in`(ids))
            .execute()
    }

    /** 유효시간이 지난 SENT challenge를 EXPIRED로 전환하고 code digest를 즉시 제거한다. */
    override fun expireSentChallenges(command: AuthCleanupBatchCommand): Int {
        val ids =
            dsl
                .select(EMAIL_VERIFICATION_CHALLENGES.ID)
                .from(EMAIL_VERIFICATION_CHALLENGES)
                .where(EMAIL_VERIFICATION_CHALLENGES.STATUS.eq(EmailVerificationChallengeStatus.SENT.name))
                .and(EMAIL_VERIFICATION_CHALLENGES.EXPIRES_AT.le(command.now))
                .orderBy(EMAIL_VERIFICATION_CHALLENGES.EXPIRES_AT, EMAIL_VERIFICATION_CHALLENGES.ID)
                .limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch(EMAIL_VERIFICATION_CHALLENGES.ID)
        if (ids.isEmpty()) return 0

        return dsl
            .update(EMAIL_VERIFICATION_CHALLENGES)
            .set(EMAIL_VERIFICATION_CHALLENGES.CODE_DIGEST, null as String?)
            .set(EMAIL_VERIFICATION_CHALLENGES.STATUS, EmailVerificationChallengeStatus.EXPIRED.name)
            .set(EMAIL_VERIFICATION_CHALLENGES.COMPLETED_AT, command.now)
            .set(EMAIL_VERIFICATION_CHALLENGES.UPDATED_AT, command.now)
            .where(EMAIL_VERIFICATION_CHALLENGES.ID.`in`(ids))
            .execute()
    }

    /** 절대 만료된 활성 WEB session을 폐기하고 refresh digest를 제거해 active unique를 해제한다. */
    override fun revokeExpiredSessions(command: AuthCleanupBatchCommand): Int {
        val ids =
            dsl
                .select(ACCOUNT_LOGIN_SESSIONS.ID)
                .from(ACCOUNT_LOGIN_SESSIONS)
                .where(ACCOUNT_LOGIN_SESSIONS.REFRESH_TOKEN_DIGEST.isNotNull)
                .and(ACCOUNT_LOGIN_SESSIONS.REVOKED_AT.isNull)
                .and(ACCOUNT_LOGIN_SESSIONS.REFRESH_EXPIRES_AT.le(command.now))
                .orderBy(ACCOUNT_LOGIN_SESSIONS.REFRESH_EXPIRES_AT, ACCOUNT_LOGIN_SESSIONS.ID)
                .limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch(ACCOUNT_LOGIN_SESSIONS.ID)
        if (ids.isEmpty()) return 0

        return dsl
            .update(ACCOUNT_LOGIN_SESSIONS)
            .set(ACCOUNT_LOGIN_SESSIONS.REFRESH_TOKEN_DIGEST, null as String?)
            .set(ACCOUNT_LOGIN_SESSIONS.REVOKED_AT, command.now)
            .set(ACCOUNT_LOGIN_SESSIONS.REVOKE_REASON, AccountLoginSessionRevokeReason.REFRESH_TOKEN_EXPIRED.name)
            .set(ACCOUNT_LOGIN_SESSIONS.REPLACED_BY_SESSION_ID, null as UUID?)
            .set(ACCOUNT_LOGIN_SESSIONS.UPDATED_AT, command.now)
            .where(ACCOUNT_LOGIN_SESSIONS.ID.`in`(ids))
            .execute()
    }

    /** 소비·무효화·만료 중 실제 종료 기준이 retention cutoff를 지난 grant를 먼저 삭제한다. */
    override fun deleteRetainedGrants(command: AuthCleanupBatchCommand): Int {
        val terminalAt = DSL.coalesce(SIGNUP_GRANTS.CONSUMED_AT, SIGNUP_GRANTS.INVALIDATED_AT, SIGNUP_GRANTS.EXPIRES_AT)
        val ids =
            dsl
                .select(SIGNUP_GRANTS.ID)
                .from(SIGNUP_GRANTS)
                .where(terminalAt.le(command.challengeRetentionCutoff))
                .orderBy(terminalAt, SIGNUP_GRANTS.ID)
                .limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch(SIGNUP_GRANTS.ID)
        if (ids.isEmpty()) return 0

        return dsl.deleteFrom(SIGNUP_GRANTS).where(SIGNUP_GRANTS.ID.`in`(ids)).execute()
    }

    /** retention을 지난 terminal challenge 중 어떤 grant도 참조하지 않는 행만 삭제한다. */
    override fun deleteRetainedChallenges(command: AuthCleanupBatchCommand): Int {
        val terminalStatuses =
            listOf(
                EmailVerificationChallengeStatus.VERIFIED,
                EmailVerificationChallengeStatus.SEND_FAILED,
                EmailVerificationChallengeStatus.SUPERSEDED,
                EmailVerificationChallengeStatus.EXPIRED,
                EmailVerificationChallengeStatus.LOCKED,
            ).map { it.name }
        val ids =
            dsl
                .select(EMAIL_VERIFICATION_CHALLENGES.ID)
                .from(EMAIL_VERIFICATION_CHALLENGES)
                .where(EMAIL_VERIFICATION_CHALLENGES.STATUS.`in`(terminalStatuses))
                .and(EMAIL_VERIFICATION_CHALLENGES.COMPLETED_AT.le(command.challengeRetentionCutoff))
                .andNotExists(
                    DSL
                        .selectOne()
                        .from(SIGNUP_GRANTS)
                        .where(
                            SIGNUP_GRANTS.VERIFICATION_CHALLENGE_ID.eq(EMAIL_VERIFICATION_CHALLENGES.ID),
                        ),
                ).orderBy(EMAIL_VERIFICATION_CHALLENGES.COMPLETED_AT, EMAIL_VERIFICATION_CHALLENGES.ID)
                .limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch(EMAIL_VERIFICATION_CHALLENGES.ID)
        if (ids.isEmpty()) return 0

        return dsl
            .deleteFrom(EMAIL_VERIFICATION_CHALLENGES)
            .where(EMAIL_VERIFICATION_CHALLENGES.ID.`in`(ids))
            .execute()
    }

    /** window 종료 후 counter retention을 지난 복합 PK를 만료 시각·scope·digest 순으로 삭제한다. */
    override fun deleteRetainedCounters(command: AuthCleanupBatchCommand): Int {
        val keys =
            dsl
                .select(AUTH_RATE_LIMIT_COUNTERS.SCOPE, AUTH_RATE_LIMIT_COUNTERS.SUBJECT_DIGEST)
                .from(AUTH_RATE_LIMIT_COUNTERS)
                .where(AUTH_RATE_LIMIT_COUNTERS.EXPIRES_AT.le(command.counterRetentionCutoff))
                .orderBy(
                    AUTH_RATE_LIMIT_COUNTERS.EXPIRES_AT,
                    AUTH_RATE_LIMIT_COUNTERS.SCOPE,
                    AUTH_RATE_LIMIT_COUNTERS.SUBJECT_DIGEST,
                ).limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch()
        if (keys.isEmpty()) return 0

        val keyRows = keys.map { DSL.row(it.value1(), it.value2()) }
        return dsl
            .deleteFrom(AUTH_RATE_LIMIT_COUNTERS)
            .where(
                DSL
                    .row(AUTH_RATE_LIMIT_COUNTERS.SCOPE, AUTH_RATE_LIMIT_COUNTERS.SUBJECT_DIGEST)
                    .`in`(keyRows),
            ).execute()
    }

    /** retention을 지난 폐기 session 중 다른 session의 replacement 이력으로 참조되지 않는 행만 삭제한다. */
    override fun deleteRetainedSessions(command: AuthCleanupBatchCommand): Int {
        val replacement = ACCOUNT_LOGIN_SESSIONS.`as`("replacement")
        val ids =
            dsl
                .select(ACCOUNT_LOGIN_SESSIONS.ID)
                .from(ACCOUNT_LOGIN_SESSIONS)
                .where(ACCOUNT_LOGIN_SESSIONS.REVOKED_AT.le(command.sessionRetentionCutoff))
                .andNotExists(
                    DSL
                        .selectOne()
                        .from(replacement)
                        .where(replacement.REPLACED_BY_SESSION_ID.eq(ACCOUNT_LOGIN_SESSIONS.ID)),
                ).orderBy(ACCOUNT_LOGIN_SESSIONS.REVOKED_AT, ACCOUNT_LOGIN_SESSIONS.ID)
                .limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch(ACCOUNT_LOGIN_SESSIONS.ID)
        if (ids.isEmpty()) return 0

        return dsl.deleteFrom(ACCOUNT_LOGIN_SESSIONS).where(ACCOUNT_LOGIN_SESSIONS.ID.`in`(ids)).execute()
    }
}
