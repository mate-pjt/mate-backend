package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.domain.auth.entity.AccountLoginSession
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountLoginSessionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_LOGIN_SESSIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** Account 로그인 session의 활성 상태와 폐기 이력을 jOOQ로 저장한다. */
@Repository
class AccountLoginSessionPersistenceAdapter(
    private val dsl: DSLContext,
) : AccountLoginSessionPort {
    /** refresh credential 불변식을 검증한 신규 로그인 session을 저장한다. */
    override fun insert(command: AccountLoginSessionInsertCommand): AccountLoginSessionRecord {
        validate(command)
        return dsl
            .insertInto(ACCOUNT_LOGIN_SESSIONS)
            .set(ACCOUNT_LOGIN_SESSIONS.ID, command.id)
            .set(ACCOUNT_LOGIN_SESSIONS.ACCOUNT_ID, command.accountId)
            .set(ACCOUNT_LOGIN_SESSIONS.CLIENT_TYPE, command.clientType.name)
            .set(ACCOUNT_LOGIN_SESSIONS.REFRESH_TOKEN_DIGEST, command.refreshTokenDigest)
            .set(ACCOUNT_LOGIN_SESSIONS.REFRESH_EXPIRES_AT, command.refreshExpiresAt)
            .set(ACCOUNT_LOGIN_SESSIONS.LAST_REFRESHED_AT, command.lastRefreshedAt)
            .set(ACCOUNT_LOGIN_SESSIONS.REVOKED_AT, command.revokedAt)
            .set(ACCOUNT_LOGIN_SESSIONS.REVOKE_REASON, command.revokeReason?.name)
            .set(ACCOUNT_LOGIN_SESSIONS.REPLACED_BY_SESSION_ID, command.replacedBySessionId)
            .set(ACCOUNT_LOGIN_SESSIONS.CREATED_AT, command.createdAt)
            .set(ACCOUNT_LOGIN_SESSIONS.UPDATED_AT, command.createdAt)
            .returning()
            .fetchOne()
            ?.toResult()
            ?: persistenceError("로그인 session 저장 결과가 없습니다. id=${command.id}")
    }

    /** 상태 전이가 필요 없는 조회를 위해 session을 ID로 읽는다. */
    override fun findById(sessionId: UUID): AccountLoginSessionRecord? =
        dsl
            .selectFrom(ACCOUNT_LOGIN_SESSIONS)
            .where(ACCOUNT_LOGIN_SESSIONS.ID.eq(sessionId))
            .fetchOne()
            ?.toResult()

    /** refresh 회전·폐기가 끝날 때까지 대상 session 행을 잠가 읽는다. */
    override fun findByIdForUpdate(sessionId: UUID): AccountLoginSessionRecord? =
        dsl
            .selectFrom(ACCOUNT_LOGIN_SESSIONS)
            .where(ACCOUNT_LOGIN_SESSIONS.ID.eq(sessionId))
            .forUpdate()
            .fetchOne()
            ?.toResult()

    /** Account와 client 종류가 같은 미폐기 session을 잠가 단일 활성 session 정책을 직렬화한다. */
    override fun findUnrevokedByAccountAndClientForUpdate(
        accountId: Long,
        clientType: AuthClientType,
    ): AccountLoginSessionRecord? =
        dsl
            .selectFrom(ACCOUNT_LOGIN_SESSIONS)
            .where(ACCOUNT_LOGIN_SESSIONS.ACCOUNT_ID.eq(accountId))
            .and(ACCOUNT_LOGIN_SESSIONS.CLIENT_TYPE.eq(clientType.name))
            .and(ACCOUNT_LOGIN_SESSIONS.REFRESH_TOKEN_DIGEST.isNotNull)
            .and(ACCOUNT_LOGIN_SESSIONS.REVOKED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?.toResult()

    /** refresh 토큰 교체 또는 세션 폐기 결과를 정확히 한 행에 반영한다. */
    override fun update(command: AccountLoginSessionUpdateCommand): Boolean {
        val affected =
            dsl
                .update(ACCOUNT_LOGIN_SESSIONS)
                .set(ACCOUNT_LOGIN_SESSIONS.REFRESH_TOKEN_DIGEST, command.refreshTokenDigest)
                .set(ACCOUNT_LOGIN_SESSIONS.LAST_REFRESHED_AT, command.lastRefreshedAt)
                .set(ACCOUNT_LOGIN_SESSIONS.REVOKED_AT, command.revokedAt)
                .set(ACCOUNT_LOGIN_SESSIONS.REVOKE_REASON, command.revokeReason?.name)
                .set(ACCOUNT_LOGIN_SESSIONS.REPLACED_BY_SESSION_ID, command.replacedBySessionId)
                .set(ACCOUNT_LOGIN_SESSIONS.UPDATED_AT, command.updatedAt)
                .where(ACCOUNT_LOGIN_SESSIONS.ID.eq(command.id))
                .execute()
        return affected.toUpdateResult(command.id)
    }

    /** 저장 전에 refresh 토큰 검증값, 만료·폐기 시각과 폐기 사유의 조합을 도메인 규칙으로 확인한다. */
    private fun validate(command: AccountLoginSessionInsertCommand) {
        AccountLoginSession(
            accountId = command.accountId,
            clientType = command.clientType,
            refreshTokenDigest = command.refreshTokenDigest,
            refreshExpiresAt = command.refreshExpiresAt,
            lastRefreshedAt = command.lastRefreshedAt,
            revokedAt = command.revokedAt,
            revokeReason = command.revokeReason,
            replacedBySessionId = command.replacedBySessionId,
            createdAt = command.createdAt,
        )
    }

    /** DB 행의 refresh 토큰과 폐기 정보가 활성 또는 폐기 상태로 올바른지 검증해 조회 결과로 변환한다. */
    private fun AccountLoginSessionsRecord.toResult(): AccountLoginSessionRecord {
        val session =
            AccountLoginSession(
                accountId = required(accountId, "로그인 session 계정 ID가 없습니다."),
                clientType = enumValue(required(clientType, "로그인 session client type이 없습니다.")),
                refreshTokenDigest = refreshTokenDigest,
                refreshExpiresAt = required(refreshExpiresAt, "로그인 session 절대 만료 시각이 없습니다."),
                lastRefreshedAt = required(lastRefreshedAt, "로그인 session 최근 회전 시각이 없습니다."),
                revokedAt = revokedAt,
                revokeReason = revokeReason?.let { enumValue<AccountLoginSessionRevokeReason>(it) },
                replacedBySessionId = replacedBySessionId,
                createdAt = required(createdAt, "로그인 session 생성 시각이 없습니다."),
            )
        return AccountLoginSessionRecord(
            id = required(id, "로그인 session ID가 없습니다."),
            accountId = session.accountId,
            clientType = session.clientType,
            refreshTokenDigest = session.refreshTokenDigest,
            refreshExpiresAt = session.refreshExpiresAt,
            lastRefreshedAt = session.lastRefreshedAt,
            revokedAt = session.revokedAt,
            revokeReason = session.revokeReason,
            replacedBySessionId = session.replacedBySessionId,
            createdAt = session.createdAt,
            updatedAt = required(updatedAt, "로그인 session 수정 시각이 없습니다."),
        )
    }

    /** 알 수 없는 DB enum 문자열을 내부 영속성 오류로 변환한다. */
    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        runCatching { enumValueOf<T>(value) }
            .getOrElse { persistenceError("저장된 enum 값이 올바르지 않습니다. value=$value", it) }

    /** 단일 session update라는 adapter 계약을 검증한다. */
    private fun Int.toUpdateResult(id: UUID): Boolean =
        when (this) {
            0 -> false
            1 -> true
            else -> persistenceError("로그인 session 수정이 둘 이상의 행에 적용됐습니다. id=$id, rows=$this")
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
