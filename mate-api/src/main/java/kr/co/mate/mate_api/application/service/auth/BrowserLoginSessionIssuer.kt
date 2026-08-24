package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.domain.auth.entity.AccountLoginSession
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** 잠긴 Account의 기존 WEB session을 교체하고 새 refresh session을 저장하는 공통 transaction 내부 책임이다. */
@Component
class BrowserLoginSessionIssuer(
    private val loginSessionPort: AccountLoginSessionPort,
    private val properties: AuthenticationProperties,
) {
    /** 호출자가 Account를 잠근 transaction 안에서 단일 WEB session 정책을 적용한다. */
    fun issue(
        accountId: Long,
        sessionId: UUID,
        refreshToken: GeneratedRefreshToken,
        transactionNow: OffsetDateTime,
    ): BrowserLoginSessionIssueResult {
        check(refreshToken.sessionId == sessionId) { "Refresh token session ID가 로그인 session ID와 다릅니다." }
        val replacedSessionId = replaceExistingWebSession(accountId, sessionId, transactionNow)
        val refreshExpiresAt = transactionNow.plus(properties.refreshSessionValidity)
        val newSession =
            AccountLoginSession(
                accountId = accountId,
                clientType = AuthClientType.WEB,
                refreshTokenDigest = refreshToken.digest,
                refreshExpiresAt = refreshExpiresAt,
                lastRefreshedAt = transactionNow,
                createdAt = transactionNow,
            )
        loginSessionPort.insert(newSession.toInsertCommand(sessionId))
        return BrowserLoginSessionIssueResult(sessionId, refreshToken, refreshExpiresAt, replacedSessionId)
    }

    /** 현재 미폐기 WEB session을 절대 만료 여부에 맞는 사유로 폐기하고 refresh digest를 제거한다. */
    private fun replaceExistingWebSession(
        accountId: Long,
        newSessionId: UUID,
        transactionNow: OffsetDateTime,
    ): UUID? {
        val existing =
            loginSessionPort.findUnrevokedByAccountAndClientForUpdate(accountId, AuthClientType.WEB)
                ?: return null
        val session = existing.toDomain()
        if (existing.refreshExpiresAt <= transactionNow) {
            session.revoke(AccountLoginSessionRevokeReason.REFRESH_TOKEN_EXPIRED, transactionNow)
        } else {
            session.revoke(AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN, transactionNow, newSessionId)
        }
        if (!loginSessionPort.update(session.toUpdateCommand(existing.id, transactionNow))) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
        return existing.id.takeIf { session.revokeReason == AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN }
    }

    /** 신규 WEB session 도메인 값을 persistence insert command로 변환한다. */
    private fun AccountLoginSession.toInsertCommand(id: UUID): AccountLoginSessionInsertCommand =
        AccountLoginSessionInsertCommand(
            id = id,
            accountId = accountId,
            clientType = clientType,
            refreshTokenDigest = refreshTokenDigest,
            refreshExpiresAt = refreshExpiresAt,
            lastRefreshedAt = lastRefreshedAt,
            revokedAt = revokedAt,
            revokeReason = revokeReason,
            replacedBySessionId = replacedBySessionId,
            createdAt = createdAt,
        )

    /** 저장된 WEB session을 폐기 전이를 검증하는 도메인 객체로 복원한다. */
    private fun AccountLoginSessionRecord.toDomain(): AccountLoginSession =
        AccountLoginSession(
            accountId = accountId,
            clientType = clientType,
            refreshTokenDigest = refreshTokenDigest,
            refreshExpiresAt = refreshExpiresAt,
            lastRefreshedAt = lastRefreshedAt,
            revokedAt = revokedAt,
            revokeReason = revokeReason,
            replacedBySessionId = replacedBySessionId,
            createdAt = createdAt,
        )

    /** 폐기한 WEB session 도메인 값을 persistence update command로 변환한다. */
    private fun AccountLoginSession.toUpdateCommand(
        id: UUID,
        updatedAt: OffsetDateTime,
    ): AccountLoginSessionUpdateCommand =
        AccountLoginSessionUpdateCommand(
            id = id,
            refreshTokenDigest = refreshTokenDigest,
            lastRefreshedAt = lastRefreshedAt,
            revokedAt = revokedAt,
            revokeReason = revokeReason,
            replacedBySessionId = replacedBySessionId,
            updatedAt = updatedAt,
        )
}

/** 새 WEB session과 교체된 이전 session ID를 호출자 transaction에 반환한다. */
class BrowserLoginSessionIssueResult(
    val sessionId: UUID,
    val refreshToken: GeneratedRefreshToken,
    val refreshExpiresAt: OffsetDateTime,
    val replacedSessionId: UUID?,
) {
    /** refresh token과 digest가 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String =
        "BrowserLoginSessionIssueResult(sessionId=$sessionId, replacedSessionId=$replacedSessionId, credential=[REDACTED])"
}
