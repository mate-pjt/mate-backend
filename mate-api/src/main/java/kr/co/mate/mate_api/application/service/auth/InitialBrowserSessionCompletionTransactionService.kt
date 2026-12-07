package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationCompanyMembership
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.service.auth.oauth.OAuthFrontendOriginPolicy
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 인증된 로그인 시도를 잠금 검증하고 시도 소비·기존 세션 교체·새 세션 발급을 함께 확정한다. */
@Service
class InitialBrowserSessionCompletionTransactionService(
    private val authorizations: OAuthAuthorizationTransactionPort,
    private val accounts: AccountPort,
    private val oauthSecrets: OAuthSecretPort,
    private val browserSessionIssuer: BrowserLoginSessionIssuer,
    private val accessTokens: AccessTokenIssuerPort,
    private val memberships: CompanyMembershipQueryPort,
    private val originPolicy: OAuthFrontendOriginPolicy,
    private val clock: Clock,
) {
    private val roleResolver = CompanyRoleResolver()

    /**
     * OAuth 시도 → 회원 → 로그인 세션 순서로 잠그고 완료 입력 계약을 원자적으로 집행한다.
     * @param prepared 시도 ID·Origin·쿠키 해시와 아직 저장하지 않은 새 Refresh Token
     * @return 커밋할 인증 응답과 감사 기록에 필요한 이전 세션 ID
     * @throws MateException 입력 use case의 검증 실패 또는 세션·시도 저장 불변식 위반
     */
    @Transactional
    fun complete(prepared: PreparedInitialBrowserSessionCompletion): InitialBrowserSessionCompletionOutcome {
        // 같은 시도를 동시에 완료해도 먼저 잠근 요청 하나만 새 세션을 만들 수 있다.
        val authorization = authorizations.findByIdForUpdate(prepared.flowId) ?: invalidSession()
        val accountId = authorization.authenticatedAccountId ?: invalidSession()
        val expiresAt = authorization.sessionCompletionExpiresAt ?: invalidSession()
        if (authorization.provider != prepared.provider ||
            authorization.status != OAuthAuthorizationStatus.COMPLETED ||
            authorization.sessionCompletedAt != null ||
            expiresAt <= OffsetDateTime.now(clock) ||
            !oauthSecrets.matchesDigest(prepared.browserBindingDigest, authorization.browserBindingDigest)
        ) {
            invalidSession()
        }
        originPolicy.validateCompletionOrigin(prepared.requestOrigin, authorization.returnOrigin)

        // 회원 잠금 대기 중 기한이 지났거나 계정이 비활성화되었을 수 있어 발급 직전에 다시 확인한다.
        val account = accounts.findByIdForUpdate(accountId)
        val transactionNow = OffsetDateTime.now(clock)
        if (expiresAt <= transactionNow) invalidSession()
        if (account == null || account.deletedAt != null || account.status != AccountStatus.ACTIVE) {
            throw MateException(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        }
        if (!authorizations.consumeSessionCompletion(prepared.flowId, transactionNow)) invalidSession()
        val session = browserSessionIssuer.issue(account.id, prepared.refreshToken.sessionId, prepared.refreshToken, transactionNow)

        // 토큰·회사 문맥 생성이 실패하면 위 시도 소비와 세션 교체도 함께 롤백된다.
        val issued = accessTokens.issue(AccessTokenIssueCommand(account.id, session.sessionId, transactionNow))
        val membership = memberships.findActiveByAccountId(account.id)
        if (membership != null && (membership.accountId != account.id || membership.status != CompanyMembershipStatus.ACTIVE)) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "활성 회사 membership 조회 결과가 Account와 일치하지 않습니다.")
        }
        val authentication =
            LoginResult(
                account.id,
                account.email,
                session.sessionId,
                AuthenticationAccessToken(issued.value, issued.expiresAt),
                BrowserRefreshToken(session.sessionId, session.refreshToken.value),
                session.refreshExpiresAt,
                membership?.let { AuthenticationCompanyMembership(it.companyId, roleResolver.resolve(it.permissions)) },
                nickname = account.name,
            )
        return InitialBrowserSessionCompletionOutcome(authentication, session.replacedSessionId)
    }

    /** 미존재·미인증·만료·재사용·다른 브라우저를 같은 외부 오류로 축소한다. */
    private fun invalidSession(): Nothing = throw MateException(AuthenticationErrorCode.SESSION_INVALID)
}

/** 로그인 완료 트랜잭션에 필요한 시도·프론트·검증값과 발급 후보 토큰이다. */
class PreparedInitialBrowserSessionCompletion(
    val flowId: UUID,
    val requestOrigin: String,
    val browserBindingDigest: String,
    val refreshToken: GeneratedRefreshToken,
    val provider: SocialAuthProvider = SocialAuthProvider.GOOGLE,
) {
    /**
     * 토큰 원문과 쿠키 검증값을 로그에서 제외한다.
     * @return 시도 ID와 비밀값 숨김 표시만 포함한 문자열
     */
    override fun toString(): String = "PreparedInitialBrowserSessionCompletion(flowId=$flowId, secrets=[REDACTED])"
}

/** 로그인 완료 결과와, 커밋 후 세션 교체 감사 기록에 사용할 식별자다. */
class InitialBrowserSessionCompletionOutcome(
    val authentication: LoginResult,
    val replacedSessionId: UUID?,
)
