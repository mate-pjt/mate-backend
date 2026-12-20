package kr.co.mate.mate_api.application.service.testfixture

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.IssuedAccessToken
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureAccountPort
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssueResult
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssuer
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class TestFixtureSessionServiceTest {
    private val fixtureAccounts = mock(TestFixtureAccountPort::class.java)
    private val accounts = mock(AccountPort::class.java)
    private val secrets = mock(AuthenticationSecretPort::class.java)
    private val issuer = mock(BrowserLoginSessionIssuer::class.java)
    private val accessTokens = mock(AccessTokenIssuerPort::class.java)
    private val memberships = mock(CompanyMembershipQueryPort::class.java)
    private val clock = mock(Clock::class.java)
    private val service = TestFixtureSessionService(fixtureAccounts, accounts, secrets, issuer, accessTokens, memberships, clock)

    @BeforeEach
    fun setUp() {
        `when`(clock.zone).thenReturn(ZoneOffset.UTC)
        `when`(clock.instant()).thenReturn(NOW.toInstant())
        `when`(secrets.generateRefreshToken(anyUuid())).thenReturn(TOKEN)
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(issuer.issue(ACCOUNT_ID, SESSION_ID, TOKEN, NOW))
            .thenReturn(BrowserLoginSessionIssueResult(SESSION_ID, TOKEN, NOW.plusDays(7), null))
        `when`(accessTokens.issue(AccessTokenIssueCommand(ACCOUNT_ID, SESSION_ID, NOW)))
            .thenReturn(IssuedAccessToken("signed.access.jwt", NOW.plusMinutes(30)))
    }

    @Test
    fun `이미 있는 테스트 계정은 새로 만들지 않고 잠근 뒤 세션을 발급한다`() {
        `when`(fixtureAccounts.lockAndFindIdByEmail(T1_EMAIL)).thenReturn(ACCOUNT_ID)

        val result = service.start("T1")

        assertThat(result.accountId).isEqualTo(ACCOUNT_ID)
        assertThat(result.loginSessionId).isEqualTo(SESSION_ID)
        assertThat(result.accessToken.value).isEqualTo("signed.access.jwt")
        assertThat(result.companyMembership).isNull()
        verify(accounts, never()).insert(anyInsert())
        inOrder(fixtureAccounts, accounts, issuer).apply {
            verify(fixtureAccounts).lockAndFindIdByEmail(T1_EMAIL)
            verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            verify(issuer).issue(ACCOUNT_ID, SESSION_ID, TOKEN, NOW)
        }
    }

    @Test
    fun `계정 잠금을 기다린 뒤의 시각으로 세션을 교체한다`() {
        var locked = false
        `when`(fixtureAccounts.lockAndFindIdByEmail(T1_EMAIL)).thenReturn(ACCOUNT_ID)
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenAnswer {
            locked = true
            account()
        }
        `when`(clock.instant()).thenAnswer { if (locked) LATER.toInstant() else NOW.toInstant() }
        `when`(issuer.issue(ACCOUNT_ID, SESSION_ID, TOKEN, LATER))
            .thenReturn(BrowserLoginSessionIssueResult(SESSION_ID, TOKEN, LATER.plusDays(7), null))
        `when`(accessTokens.issue(AccessTokenIssueCommand(ACCOUNT_ID, SESSION_ID, LATER)))
            .thenReturn(IssuedAccessToken("signed.access.jwt", LATER.plusMinutes(30)))

        service.start("T1")

        verify(issuer).issue(ACCOUNT_ID, SESSION_ID, TOKEN, LATER)
        verify(accessTokens).issue(AccessTokenIssueCommand(ACCOUNT_ID, SESSION_ID, LATER))
    }

    @Test
    fun `테스트 계정이 없으면 정해 둔 메일과 이름의 활성 계정을 만든다`() {
        `when`(fixtureAccounts.lockAndFindIdByEmail(T1_EMAIL)).thenReturn(null)
        `when`(accounts.insert(anyInsert())).thenReturn(account())

        service.start("T1")

        val captor = ArgumentCaptor.forClass(AccountInsertCommand::class.java)
        verify(accounts).insert(capture(captor))
        assertThat(captor.value.email.value).isEqualTo(T1_EMAIL)
        assertThat(captor.value.name).isEqualTo("테스트 계정 1")
        assertThat(captor.value.status).isEqualTo(AccountStatus.ACTIVE)
        verify(issuer).issue(ACCOUNT_ID, SESSION_ID, TOKEN, NOW)
    }

    @Test
    fun `목록에 없는 키로는 어떤 계정도 찾지 않는다`() {
        val error = assertThrows<MateException> { service.start("admin") }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        verifyNoInteractions(fixtureAccounts, accounts, issuer, accessTokens)
    }

    @Test
    fun `비활성 테스트 계정은 세션을 발급하지 않는다`() {
        `when`(fixtureAccounts.lockAndFindIdByEmail(T1_EMAIL)).thenReturn(ACCOUNT_ID)
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(AccountStatus.SUSPENDED))

        val error = assertThrows<MateException> { service.start("T1") }

        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        verifyNoInteractions(issuer, accessTokens)
    }

    private fun anyUuid(): UUID {
        any<UUID>()
        return SESSION_ID
    }

    private fun anyInsert(): AccountInsertCommand {
        any<AccountInsertCommand>()
        return PLACEHOLDER_INSERT
    }

    private fun capture(captor: ArgumentCaptor<AccountInsertCommand>): AccountInsertCommand {
        captor.capture()
        return PLACEHOLDER_INSERT
    }

    private fun account(status: AccountStatus = AccountStatus.ACTIVE) =
        AccountRecord(ACCOUNT_ID, Email.of(T1_EMAIL), "테스트 계정 1", null, null, NOW, false, status, NOW, NOW, null)

    private companion object {
        const val ACCOUNT_ID = 31L
        const val T1_EMAIL = "t1@mate-test-fixture.invalid"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-12-20T03:00:00Z")
        val LATER: OffsetDateTime = NOW.plusSeconds(5)
        val SESSION_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000081")
        val TOKEN = GeneratedRefreshToken(SESSION_ID, "$SESSION_ID.${"R".repeat(43)}", "digest")
        val PLACEHOLDER_INSERT =
            AccountInsertCommand(Email.of(T1_EMAIL), null, null, null, null, false, AccountStatus.ACTIVE, NOW)
    }
}
