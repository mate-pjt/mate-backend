package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationCompanyMembership
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.RefreshResult
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.entity.AccountLoginSession
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** Account 다음 session 순서로 잠가 refresh 회전과 logout 폐기를 deadlock 없이 직렬화한다. */
@Service
class BrowserSessionTransactionService(
    private val accountPort: AccountPort,
    private val loginSessionPort: AccountLoginSessionPort,
    private val secrets: AuthenticationSecretPort,
    private val accessTokenIssuerPort: AccessTokenIssuerPort,
    private val companyMembershipPort: CompanyMembershipQueryPort,
    private val clock: Clock,
) {
    private val roleResolver = CompanyRoleResolver()

    /** Account·session 현재 상태를 재검증하고 digest 회전, JWT 발급, membership 조회를 한 transaction에 반영한다. */
    @Transactional
    fun refresh(prepared: PreparedRefresh): BrowserRefreshOutcome {
        val account = accountPort.findByIdForUpdate(prepared.accountId)
        val stored = loginSessionPort.findByIdForUpdate(prepared.submitted.sessionId)
        val transactionNow = OffsetDateTime.now(clock)
        if (stored == null || stored.accountId != prepared.accountId || stored.clientType != AuthClientType.WEB) {
            return BrowserRefreshOutcome.SessionInvalid
        }
        if (stored.revokeReason == AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN) {
            return BrowserRefreshOutcome.SessionReplaced
        }
        if (account == null || account.deletedAt != null || account.status != AccountStatus.ACTIVE) {
            return BrowserRefreshOutcome.AccountNotActive
        }
        if (stored.revokedAt != null || stored.refreshTokenDigest == null) {
            return BrowserRefreshOutcome.SessionInvalid
        }

        val session = stored.toDomain()
        if (stored.refreshExpiresAt <= transactionNow) {
            session.revoke(AccountLoginSessionRevokeReason.REFRESH_TOKEN_EXPIRED, transactionNow)
            persist(session, stored.id, transactionNow)
            return BrowserRefreshOutcome.SessionInvalid
        }
        if (!secrets.matchesRefreshTokenDigest(prepared.submitted.digest, stored.refreshTokenDigest)) {
            session.revoke(AccountLoginSessionRevokeReason.REFRESH_TOKEN_MISMATCH, transactionNow)
            persist(session, stored.id, transactionNow)
            return BrowserRefreshOutcome.RefreshTokenMismatch
        }
        check(prepared.replacement.sessionId == stored.id) { "교체 refresh token의 session ID가 잠근 session과 다릅니다." }

        session.rotateRefreshToken(prepared.replacement.digest, transactionNow)
        persist(session, stored.id, transactionNow)
        val issued = accessTokenIssuerPort.issue(AccessTokenIssueCommand(account.id, stored.id, transactionNow))
        val membership = companyMembershipPort.findActiveByAccountId(account.id)
        if (membership != null &&
            (membership.accountId != account.id || membership.status != CompanyMembershipStatus.ACTIVE)
        ) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "활성 회사 membership 조회 결과가 Account와 일치하지 않습니다.")
        }
        return BrowserRefreshOutcome.Succeeded(
            RefreshResult(
                accountId = account.id,
                email = account.email,
                nickname = account.name,
                loginSessionId = stored.id,
                accessToken = AuthenticationAccessToken(issued.value, issued.expiresAt),
                refreshToken = BrowserRefreshToken(prepared.replacement.sessionId, prepared.replacement.value),
                refreshExpiresAt = stored.refreshExpiresAt,
                companyMembership = membership?.let { AuthenticationCompanyMembership(it.companyId, roleResolver.resolve(it.permissions)) },
            ),
        )
    }

    /** 제출 digest가 현재 session credential과 일치할 때만 USER_LOGOUT으로 폐기한다. */
    @Transactional
    fun logout(prepared: PreparedLogout): Boolean {
        accountPort.findByIdForUpdate(prepared.accountId) ?: return false
        val stored = loginSessionPort.findByIdForUpdate(prepared.submitted.sessionId) ?: return false
        val transactionNow = OffsetDateTime.now(clock)
        if (stored.accountId != prepared.accountId ||
            stored.clientType != AuthClientType.WEB ||
            stored.revokedAt != null ||
            stored.refreshTokenDigest == null ||
            !secrets.matchesRefreshTokenDigest(prepared.submitted.digest, stored.refreshTokenDigest)
        ) {
            return false
        }
        val session = stored.toDomain()
        session.revoke(AccountLoginSessionRevokeReason.USER_LOGOUT, transactionNow)
        persist(session, stored.id, transactionNow)
        return true
    }

    /** 검증된 session 전이 결과가 정확히 한 DB 행에 반영됐는지 확인한다. */
    private fun persist(
        session: AccountLoginSession,
        sessionId: UUID,
        updatedAt: OffsetDateTime,
    ) {
        if (!loginSessionPort.update(session.toUpdateCommand(sessionId, updatedAt))) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    /** 저장된 WEB session을 회전·폐기 전이를 검증하는 도메인 객체로 복원한다. */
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

    /** 회전·폐기한 session 도메인 값을 persistence update command로 변환한다. */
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

/** Refresh transaction의 성공과 cookie 삭제가 필요한 인증 실패를 commit 이후 구분한다. */
sealed interface BrowserRefreshOutcome {
    data class Succeeded(
        val result: RefreshResult,
    ) : BrowserRefreshOutcome

    data object SessionReplaced : BrowserRefreshOutcome

    data object SessionInvalid : BrowserRefreshOutcome

    data object RefreshTokenMismatch : BrowserRefreshOutcome

    data object AccountNotActive : BrowserRefreshOutcome
}
