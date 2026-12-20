package kr.co.mate.mate_api.application.service.testfixture

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationCompanyMembership
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.input.testfixture.StartTestFixtureSessionUseCase
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureAccountPort
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssuer
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.domain.testfixture.TestFixtureAccount
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 테스트 계정 찾기·만들기와 세션 발급을 한 트랜잭션으로 확정한다. 목록 밖의 계정으로는 세션을 만들지 않는다. */
@Service
@TestFixtureEnabled
class TestFixtureSessionService(
    private val fixtureAccounts: TestFixtureAccountPort,
    private val accounts: AccountPort,
    private val secrets: AuthenticationSecretPort,
    private val browserSessionIssuer: BrowserLoginSessionIssuer,
    private val accessTokens: AccessTokenIssuerPort,
    private val memberships: CompanyMembershipQueryPort,
    private val clock: Clock,
) : StartTestFixtureSessionUseCase {
    private val roleResolver = CompanyRoleResolver()

    @Transactional
    override fun start(accountKey: String?): LoginResult {
        val fixture =
            TestFixtureAccount.findByKey(accountKey)
                ?: throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "accountKey는 T1, T2, T3 중 하나여야 합니다.")
        val accountId = fixtureAccounts.lockAndFindIdByEmail(fixture.email) ?: create(fixture, OffsetDateTime.now(clock))

        // 로그인 완료와 같은 순서로 계정을 잠근 뒤 기존 WEB 세션을 교체한다.
        val account = accounts.findByIdForUpdate(accountId)
        if (account == null || account.deletedAt != null || account.status != AccountStatus.ACTIVE) {
            throw MateException(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        }
        // 잠금을 기다리는 동안 다른 요청이 세션을 바꿨을 수 있어, 잠금을 얻은 뒤의 시각으로 교체한다.
        val now = OffsetDateTime.now(clock)
        val refreshToken = secrets.generateRefreshToken(UUID.randomUUID())
        val session = browserSessionIssuer.issue(account.id, refreshToken.sessionId, refreshToken, now)
        val issued = accessTokens.issue(AccessTokenIssueCommand(account.id, session.sessionId, now))
        val membership = memberships.findActiveByAccountId(account.id)
        return LoginResult(
            account.id,
            account.email,
            session.sessionId,
            AuthenticationAccessToken(issued.value, issued.expiresAt),
            BrowserRefreshToken(session.sessionId, session.refreshToken.value),
            session.refreshExpiresAt,
            membership?.let { AuthenticationCompanyMembership(it.companyId, roleResolver.resolve(it.permissions)) },
            nickname = account.name,
        )
    }

    private fun create(
        fixture: TestFixtureAccount,
        now: OffsetDateTime,
    ): Long =
        accounts
            .insert(
                AccountInsertCommand(
                    email = Email.of(fixture.email),
                    name = fixture.displayName,
                    mobilePhone = null,
                    profileImageUrl = null,
                    emailVerifiedAt = now,
                    twoFactorEnabled = false,
                    status = AccountStatus.ACTIVE,
                    createdAt = now,
                ),
            ).id
}
