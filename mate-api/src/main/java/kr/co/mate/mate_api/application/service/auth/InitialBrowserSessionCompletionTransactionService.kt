package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationCompanyMembership
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 막 생성된 WEB session을 잠가 credential을 재확인하고 회전 없이 access 응답을 발급한다. */
@Service
class InitialBrowserSessionCompletionTransactionService(
    private val accounts: AccountPort,
    private val sessions: AccountLoginSessionPort,
    private val secrets: AuthenticationSecretPort,
    private val accessTokens: AccessTokenIssuerPort,
    private val memberships: CompanyMembershipQueryPort,
    private val properties: AuthenticationProperties,
    private val clock: Clock,
) {
    private val roleResolver = CompanyRoleResolver()

    /** account→session 잠금 순서를 지키며 동일 credential의 멱등 완료를 보장한다. */
    @Transactional
    fun complete(prepared: PreparedInitialBrowserSessionCompletion): LoginResult {
        val account = accounts.findByIdForUpdate(prepared.accountId)
        val session = sessions.findByIdForUpdate(prepared.submitted.sessionId)
        val transactionNow = OffsetDateTime.now(clock)
        if (session == null ||
            session.accountId != prepared.accountId ||
            session.clientType != AuthClientType.WEB ||
            session.revokedAt != null ||
            session.refreshTokenDigest == null ||
            session.refreshExpiresAt <= transactionNow ||
            session.createdAt.plus(properties.oauthSessionCompletionValidity) <= transactionNow ||
            !secrets.matchesRefreshTokenDigest(prepared.submitted.digest, session.refreshTokenDigest)
        ) {
            throw MateException(AuthenticationErrorCode.SESSION_INVALID)
        }
        if (account == null || account.deletedAt != null || account.status != AccountStatus.ACTIVE) {
            throw MateException(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        }
        val issued = accessTokens.issue(AccessTokenIssueCommand(account.id, session.id, transactionNow))
        val membership = memberships.findActiveByAccountId(account.id)
        if (membership != null &&
            (membership.accountId != account.id || membership.status != CompanyMembershipStatus.ACTIVE)
        ) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "활성 회사 membership 조회 결과가 Account와 일치하지 않습니다.")
        }
        return LoginResult(
            account.id,
            account.email,
            session.id,
            AuthenticationAccessToken(issued.value, issued.expiresAt),
            prepared.credential,
            session.refreshExpiresAt,
            membership?.let { AuthenticationCompanyMembership(it.companyId, roleResolver.resolve(it.permissions)) },
        )
    }
}

/** 초기 session 완료 transaction에 필요한 조회 ID와 credential을 비노출 상태로 묶는다. */
class PreparedInitialBrowserSessionCompletion(
    val accountId: Long,
    val submitted: ParsedRefreshToken,
    val credential: BrowserRefreshToken,
) {
    /** digest와 원문 credential을 문자열 출력에서 숨긴다. */
    override fun toString(): String =
        "PreparedInitialBrowserSessionCompletion(accountId=$accountId, sessionId=${submitted.sessionId}, credential=[REDACTED])"
}
