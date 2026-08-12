package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationCompanyMembership
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.entity.AccountLoginSession
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** Account 재검증, 기존 WEB session 폐기, 신규 credential 발급과 membership 조회를 원자적으로 처리한다. */
@Service
class LoginTransactionService(
    private val accountPort: AccountPort,
    private val loginSessionPort: AccountLoginSessionPort,
    private val accessTokenIssuerPort: AccessTokenIssuerPort,
    private val authRateLimits: AuthRateLimitService,
    private val companyMembershipPort: CompanyMembershipPort,
    private val properties: AuthenticationProperties,
    private val clock: Clock,
) {
    /** BCrypt에 사용한 hash snapshot을 잠근 Account와 비교한 뒤 로그인 상태 변경 전체를 한 transaction에 commit한다. */
    @Transactional
    fun login(prepared: PreparedLogin): LoginTransactionOutcome {
        val account = accountPort.findByIdForUpdate(prepared.accountId) ?: return LoginTransactionOutcome.CredentialStale
        // Account 잠금이 동시 로그인을 직렬화한 뒤 시각을 얻어, 앞서 생성된 session을 과거 시각으로 폐기하지 않게 한다.
        val transactionNow = OffsetDateTime.now(clock)
        if (account.deletedAt != null || account.passwordHash != prepared.passwordHashSnapshot) {
            return LoginTransactionOutcome.CredentialStale
        }
        if (account.status != AccountStatus.ACTIVE) {
            return LoginTransactionOutcome.AccountNotActive
        }
        if (account.email != prepared.email) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "로그인 credential의 Account 이메일이 일치하지 않습니다.")
        }
        check(prepared.refreshToken.sessionId == prepared.sessionId) { "Refresh token session ID가 로그인 session ID와 다릅니다." }

        val replacedSessionId = replaceExistingWebSession(account.id, prepared.sessionId, transactionNow)
        val refreshExpiresAt = transactionNow.plus(properties.refreshSessionValidity)
        val newSession =
            AccountLoginSession(
                accountId = account.id,
                clientType = AuthClientType.WEB,
                refreshTokenDigest = prepared.refreshToken.digest,
                refreshExpiresAt = refreshExpiresAt,
                lastRefreshedAt = transactionNow,
                createdAt = transactionNow,
            )
        loginSessionPort.insert(newSession.toInsertCommand(prepared.sessionId))
        val issuedAccessToken = accessTokenIssuerPort.issue(AccessTokenIssueCommand(account.id, prepared.sessionId, transactionNow))
        authRateLimits.resetEmailIpLoginFailures(prepared.email, prepared.clientIp, transactionNow)

        val membership = companyMembershipPort.findActiveByAccountId(account.id)
        if (membership != null &&
            (membership.accountId != account.id || membership.status != CompanyMembershipStatus.ACTIVE)
        ) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "활성 회사 membership 조회 결과가 Account와 일치하지 않습니다.")
        }
        return LoginTransactionOutcome.Succeeded(
            result =
                LoginResult(
                    accountId = account.id,
                    email = account.email,
                    loginSessionId = prepared.sessionId,
                    accessToken = AuthenticationAccessToken(issuedAccessToken.value, issuedAccessToken.expiresAt),
                    refreshToken = BrowserRefreshToken(prepared.refreshToken.sessionId, prepared.refreshToken.value),
                    refreshExpiresAt = refreshExpiresAt,
                    companyMembership = membership?.let { AuthenticationCompanyMembership(it.companyId, it.role) },
                ),
            replacedSessionId = replacedSessionId,
        )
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
}

/** BCrypt 후 성공 transaction에 전달할 credential snapshot과 새 session 재료를 비노출 상태로 묶는다. */
class PreparedLogin(
    val accountId: Long,
    val email: Email,
    val passwordHashSnapshot: String,
    val clientIp: String,
    val sessionId: UUID,
    val refreshToken: GeneratedRefreshToken,
) {
    /** 비밀번호 hash, refresh token, digest와 전체 IP가 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String =
        "PreparedLogin(accountId=$accountId, sessionId=$sessionId, credentials=[REDACTED], clientIp=[REDACTED])"
}

/** 로그인 transaction에서 commit할 성공 결과와 session을 만들지 않는 재검증 실패를 구분한다. */
sealed interface LoginTransactionOutcome {
    data class Succeeded(
        val result: LoginResult,
        val replacedSessionId: UUID? = null,
    ) : LoginTransactionOutcome

    data object CredentialStale : LoginTransactionOutcome

    data object AccountNotActive : LoginTransactionOutcome
}
