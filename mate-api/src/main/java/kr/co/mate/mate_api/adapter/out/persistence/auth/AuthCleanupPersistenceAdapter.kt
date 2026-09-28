package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthCleanupPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupFailureReason
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_LOGIN_SESSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.OAUTH_AUTHORIZATION_TRANSACTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.SOCIAL_SIGNUP_TRANSACTIONS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.util.UUID

/** OAuth·소셜 가입·WEB session의 만료 전이와 retention 삭제를 bounded query로 수행한다. */
@Repository
class AuthCleanupPersistenceAdapter(
    private val dsl: DSLContext,
) : AuthCleanupPort {
    /** callback이 시작되지 않은 만료 OAuth 요청을 PKCE 암호문과 함께 삭제한다. */
    override fun deleteExpiredPendingOAuth(command: AuthCleanupBatchCommand): Int {
        val ids =
            dsl
                .select(OAUTH_AUTHORIZATION_TRANSACTIONS.ID)
                .from(OAUTH_AUTHORIZATION_TRANSACTIONS)
                .where(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS.eq(OAuthAuthorizationStatus.PENDING.name))
                .and(OAUTH_AUTHORIZATION_TRANSACTIONS.EXPIRES_AT.le(command.now))
                .orderBy(OAUTH_AUTHORIZATION_TRANSACTIONS.EXPIRES_AT, OAUTH_AUTHORIZATION_TRANSACTIONS.ID)
                .limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch(OAUTH_AUTHORIZATION_TRANSACTIONS.ID)
        if (ids.isEmpty()) return 0

        return dsl
            .deleteFrom(OAUTH_AUTHORIZATION_TRANSACTIONS)
            .where(OAUTH_AUTHORIZATION_TRANSACTIONS.ID.`in`(ids))
            .execute()
    }

    /** 외부 callback 처리 중 유효시간을 넘긴 CLAIMED 요청을 재사용 불가능한 FAILED로 끝낸다. */
    override fun failExpiredClaimedOAuth(command: AuthCleanupBatchCommand): Int {
        val ids =
            dsl
                .select(OAUTH_AUTHORIZATION_TRANSACTIONS.ID)
                .from(OAUTH_AUTHORIZATION_TRANSACTIONS)
                .where(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS.eq(OAuthAuthorizationStatus.CLAIMED.name))
                .and(OAUTH_AUTHORIZATION_TRANSACTIONS.EXPIRES_AT.le(command.now))
                .orderBy(OAUTH_AUTHORIZATION_TRANSACTIONS.EXPIRES_AT, OAUTH_AUTHORIZATION_TRANSACTIONS.ID)
                .limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch(OAUTH_AUTHORIZATION_TRANSACTIONS.ID)
        if (ids.isEmpty()) return 0

        return dsl
            .update(OAUTH_AUTHORIZATION_TRANSACTIONS)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS, OAuthAuthorizationStatus.FAILED.name)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.FAILED_AT, command.now)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.UPDATED_AT, command.now)
            .where(OAUTH_AUTHORIZATION_TRANSACTIONS.ID.`in`(ids))
            .and(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS.eq(OAuthAuthorizationStatus.CLAIMED.name))
            .execute()
    }

    /** 삭제 대상 행만 잠그고 처리 중인 행은 건너뛰어 로그인 완료와 정리가 서로 기다리지 않게 한다. */
    override fun deleteRetainedOAuth(command: AuthCleanupBatchCommand): Int {
        val terminalAt =
            DSL.coalesce(
                OAUTH_AUTHORIZATION_TRANSACTIONS.COMPLETED_AT,
                OAUTH_AUTHORIZATION_TRANSACTIONS.FAILED_AT,
            )
        val ids =
            dsl
                .select(OAUTH_AUTHORIZATION_TRANSACTIONS.ID)
                .from(OAUTH_AUTHORIZATION_TRANSACTIONS)
                .where(
                    OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS.`in`(
                        OAuthAuthorizationStatus.COMPLETED.name,
                        OAuthAuthorizationStatus.FAILED.name,
                    ),
                ).and(terminalAt.le(command.oauthRetentionCutoff))
                // Google 인증 기록을 아직 유효한 세션 완료 요청이 사용할 수 있도록 보존한다.
                .and(
                    OAUTH_AUTHORIZATION_TRANSACTIONS.SESSION_COMPLETION_EXPIRES_AT.isNull
                        .or(OAUTH_AUTHORIZATION_TRANSACTIONS.SESSION_COMPLETION_EXPIRES_AT.le(command.now))
                        .or(OAUTH_AUTHORIZATION_TRANSACTIONS.SESSION_COMPLETED_AT.isNotNull),
                ).orderBy(terminalAt, OAUTH_AUTHORIZATION_TRANSACTIONS.ID)
                .limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch(OAUTH_AUTHORIZATION_TRANSACTIONS.ID)
        if (ids.isEmpty()) return 0

        return dsl
            .deleteFrom(OAUTH_AUTHORIZATION_TRANSACTIONS)
            .where(OAUTH_AUTHORIZATION_TRANSACTIONS.ID.`in`(ids))
            .execute()
    }

    /** 만료된 PENDING 가입 거래를 FAILED로 바꾸며 ticket digest를 같은 SQL에서 제거한다. */
    override fun failExpiredSocialSignups(command: AuthCleanupBatchCommand): Int {
        val ids =
            dsl
                .select(SOCIAL_SIGNUP_TRANSACTIONS.ID)
                .from(SOCIAL_SIGNUP_TRANSACTIONS)
                .where(SOCIAL_SIGNUP_TRANSACTIONS.STATUS.eq(SocialSignupStatus.PENDING.name))
                .and(SOCIAL_SIGNUP_TRANSACTIONS.EXPIRES_AT.le(command.now))
                .orderBy(SOCIAL_SIGNUP_TRANSACTIONS.EXPIRES_AT, SOCIAL_SIGNUP_TRANSACTIONS.ID)
                .limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch(SOCIAL_SIGNUP_TRANSACTIONS.ID)
        if (ids.isEmpty()) return 0

        return dsl
            .update(SOCIAL_SIGNUP_TRANSACTIONS)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.STATUS, SocialSignupStatus.FAILED.name)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.TOKEN_DIGEST, null as String?)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.FAILURE_REASON, SocialSignupFailureReason.TICKET_EXPIRED.name)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.FAILED_AT, command.now)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.UPDATED_AT, command.now)
            .where(SOCIAL_SIGNUP_TRANSACTIONS.ID.`in`(ids))
            .and(SOCIAL_SIGNUP_TRANSACTIONS.STATUS.eq(SocialSignupStatus.PENDING.name))
            .execute()
    }

    /** 소비·실패·교체 시각이 retention cutoff를 지난 terminal 가입 거래를 삭제한다. */
    override fun deleteRetainedSocialSignups(command: AuthCleanupBatchCommand): Int {
        val terminalAt =
            DSL.coalesce(
                SOCIAL_SIGNUP_TRANSACTIONS.CONSUMED_AT,
                SOCIAL_SIGNUP_TRANSACTIONS.FAILED_AT,
            )
        val ids =
            dsl
                .select(SOCIAL_SIGNUP_TRANSACTIONS.ID)
                .from(SOCIAL_SIGNUP_TRANSACTIONS)
                .where(
                    SOCIAL_SIGNUP_TRANSACTIONS.STATUS.`in`(
                        SocialSignupStatus.CONSUMED.name,
                        SocialSignupStatus.FAILED.name,
                        SocialSignupStatus.REPLACED.name,
                    ),
                ).and(terminalAt.le(command.socialSignupRetentionCutoff))
                .orderBy(terminalAt, SOCIAL_SIGNUP_TRANSACTIONS.ID)
                .limit(command.batchSize)
                .forUpdate()
                .skipLocked()
                .fetch(SOCIAL_SIGNUP_TRANSACTIONS.ID)
        if (ids.isEmpty()) return 0

        return dsl
            .deleteFrom(SOCIAL_SIGNUP_TRANSACTIONS)
            .where(SOCIAL_SIGNUP_TRANSACTIONS.ID.`in`(ids))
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

    /** retention을 지난 폐기 session 중 replacement 이력으로 참조되지 않는 행만 삭제한다. */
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
