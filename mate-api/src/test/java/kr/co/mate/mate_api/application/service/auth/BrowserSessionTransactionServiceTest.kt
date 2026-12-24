package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.IssuedAccessToken
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BrowserSessionTransactionServiceTest {
    private val accounts = mock(AccountPort::class.java)
    private val sessions = mock(AccountLoginSessionPort::class.java)
    private val secrets = mock(AuthenticationSecretPort::class.java)
    private val issuer = mock(AccessTokenIssuerPort::class.java)
    private val memberships = mock(CompanyMembershipPort::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-08-10T00:01:00Z"), ZoneOffset.UTC)
    private val service = BrowserSessionTransactionService(accounts, sessions, secrets, issuer, memberships, clock)

    @BeforeEach
    fun setUp() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(sessions.findByIdForUpdate(SESSION_ID)).thenReturn(session())
        `when`(sessions.update(anyUpdate())).thenReturn(true)
    }

    @Test
    fun `refresh locks account before session and rotates digest without extending absolute expiry`() {
        `when`(secrets.matchesRefreshTokenDigest(SUBMITTED_DIGEST, STORED_DIGEST)).thenReturn(true)
        `when`(issuer.issue(anyAccessIssue())).thenReturn(IssuedAccessToken(ACCESS_TOKEN, NOW.plusMinutes(30)))

        val outcome = service.refresh(preparedRefresh())

        assertThat(outcome).isInstanceOf(BrowserRefreshOutcome.Succeeded::class.java)
        val result = (outcome as BrowserRefreshOutcome.Succeeded).result
        assertThat(result.nickname).isNull()
        assertThat(result.refreshExpiresAt).isEqualTo(ABSOLUTE_EXPIRY)
        assertThat(result.loginSessionId).isEqualTo(SESSION_ID)
        assertThat(result.toString()).doesNotContain(ACCESS_TOKEN, RAW_REPLACEMENT, REPLACEMENT_DIGEST)
        inOrder(accounts, sessions).apply {
            verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            verify(sessions).findByIdForUpdate(SESSION_ID)
        }
        val update = captureUpdate()
        assertThat(update.refreshTokenDigest).isEqualTo(REPLACEMENT_DIGEST)
        assertThat(update.lastRefreshedAt).isEqualTo(NOW)
        assertThat(update.revokedAt).isNull()
        verify(issuer).issue(AccessTokenIssueCommand(ACCOUNT_ID, SESSION_ID, NOW))
    }

    @Test
    fun `refresh calculates company role from stored permissions`() {
        `when`(secrets.matchesRefreshTokenDigest(SUBMITTED_DIGEST, STORED_DIGEST)).thenReturn(true)
        `when`(issuer.issue(anyAccessIssue())).thenReturn(IssuedAccessToken(ACCESS_TOKEN, NOW.plusMinutes(30)))
        `when`(memberships.findActiveByAccountId(ACCOUNT_ID)).thenReturn(membership(CompanyPermissionPreset.AGENT))

        val result = (service.refresh(preparedRefresh()) as BrowserRefreshOutcome.Succeeded).result

        assertThat(result.companyMembership?.role).isEqualTo(CompanyRole.AGENT)
    }

    @Test
    fun `expired refresh commits expired revocation and does not issue JWT`() {
        `when`(sessions.findByIdForUpdate(SESSION_ID)).thenReturn(session(refreshExpiresAt = NOW))

        assertThat(service.refresh(preparedRefresh())).isEqualTo(BrowserRefreshOutcome.SessionInvalid)

        val update = captureUpdate()
        assertThat(update.refreshTokenDigest).isNull()
        assertThat(update.revokeReason).isEqualTo(AccountLoginSessionRevokeReason.REFRESH_TOKEN_EXPIRED)
        verifyNoInteractions(issuer, memberships)
    }

    @Test
    fun `active digest mismatch revokes session and removes stored credential`() {
        `when`(secrets.matchesRefreshTokenDigest(SUBMITTED_DIGEST, STORED_DIGEST)).thenReturn(false)

        assertThat(service.refresh(preparedRefresh())).isEqualTo(BrowserRefreshOutcome.RefreshTokenMismatch)

        val update = captureUpdate()
        assertThat(update.refreshTokenDigest).isNull()
        assertThat(update.revokeReason).isEqualTo(AccountLoginSessionRevokeReason.REFRESH_TOKEN_MISMATCH)
        verifyNoInteractions(issuer, memberships)
    }

    @Test
    fun `직전 토큰이 겹쳐 오면 세션을 끊지 않고 이미 발급한 새 토큰을 다시 돌려준다`() {
        `when`(sessions.findByIdForUpdate(SESSION_ID))
            .thenReturn(session(digest = REPLACEMENT_DIGEST, lastRefreshedAt = NOW.minusSeconds(30)))
        `when`(secrets.matchesRefreshTokenDigest(REPLACEMENT_DIGEST, REPLACEMENT_DIGEST)).thenReturn(true)
        `when`(issuer.issue(anyAccessIssue())).thenReturn(IssuedAccessToken(ACCESS_TOKEN, NOW.plusMinutes(30)))

        val outcome = service.refresh(preparedRefresh())

        assertThat(outcome).isInstanceOf(BrowserRefreshOutcome.Succeeded::class.java)
        assertThat((outcome as BrowserRefreshOutcome.Succeeded).result.refreshToken.value).isEqualTo(RAW_REPLACEMENT)
        verify(sessions, never()).update(anyUpdate())
    }

    @Test
    fun `여러 탭의 갱신이 이전 토큰과 새 토큰으로 번갈아 와도 모두 같은 새 토큰으로 이어진다`() {
        keepSessionUpdates()
        `when`(issuer.issue(anyAccessIssue())).thenReturn(IssuedAccessToken(ACCESS_TOKEN, NOW.plusMinutes(30)))

        val requests = listOf(refreshOf("A", "B"), refreshOf("B", "C"), refreshOf("A", "B"), refreshOf("A", "B"))
        val refreshed = requests.map(service::refresh)

        assertThat(refreshed.map { (it as BrowserRefreshOutcome.Succeeded).result.refreshToken.value }).containsOnly("B")
        verify(sessions, times(1)).update(anyUpdate())
    }

    @Test
    fun `갱신과 겹친 로그아웃이 직전 토큰으로 와도 세션을 끊어 두 토큰 모두 갱신할 수 없다`() {
        keepSessionUpdates()
        `when`(issuer.issue(anyAccessIssue())).thenReturn(IssuedAccessToken(ACCESS_TOKEN, NOW.plusMinutes(30)))
        service.refresh(refreshOf("A", "B"))

        val loggedOut =
            service.logout(PreparedLogout(ACCOUNT_ID, ParsedRefreshToken(SESSION_ID, "A"), GeneratedRefreshToken(SESSION_ID, "B", "B")))

        assertThat(loggedOut).isTrue()
        assertThat(service.refresh(refreshOf("A", "B"))).isEqualTo(BrowserRefreshOutcome.SessionInvalid)
        assertThat(service.refresh(refreshOf("B", "C"))).isEqualTo(BrowserRefreshOutcome.SessionInvalid)
    }

    @Test
    fun `30초가 지난 뒤 다시 온 직전 토큰은 재사용으로 보고 세션을 끊는다`() {
        `when`(sessions.findByIdForUpdate(SESSION_ID))
            .thenReturn(session(digest = REPLACEMENT_DIGEST, lastRefreshedAt = NOW.minusSeconds(31)))
        `when`(secrets.matchesRefreshTokenDigest(REPLACEMENT_DIGEST, REPLACEMENT_DIGEST)).thenReturn(true)

        assertThat(service.refresh(preparedRefresh())).isEqualTo(BrowserRefreshOutcome.RefreshTokenMismatch)

        assertThat(captureUpdate().revokeReason).isEqualTo(AccountLoginSessionRevokeReason.REFRESH_TOKEN_MISMATCH)
        verifyNoInteractions(issuer, memberships)
    }

    @Test
    fun `replaced session returns replaced outcome without comparing digest`() {
        `when`(sessions.findByIdForUpdate(SESSION_ID))
            .thenReturn(
                session(
                    digest = null,
                    revokedAt = NOW.minusSeconds(1),
                    reason = AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN,
                    replacedBy = UUID.randomUUID(),
                ),
            )

        assertThat(service.refresh(preparedRefresh())).isEqualTo(BrowserRefreshOutcome.SessionReplaced)

        verifyNoInteractions(secrets, issuer, memberships)
        verify(sessions, never()).update(anyUpdate())
    }

    @Test
    fun `invalid session relationship takes precedence over replacement and inactive account`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(status = AccountStatus.SUSPENDED))
        `when`(sessions.findByIdForUpdate(SESSION_ID))
            .thenReturn(
                session(
                    accountId = ACCOUNT_ID + 1,
                    digest = null,
                    revokedAt = NOW.minusSeconds(1),
                    reason = AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN,
                    replacedBy = UUID.randomUUID(),
                ),
            )

        assertThat(service.refresh(preparedRefresh())).isEqualTo(BrowserRefreshOutcome.SessionInvalid)

        verifyNoInteractions(secrets, issuer, memberships)
        verify(sessions, never()).update(anyUpdate())
    }

    @Test
    fun `replacement takes precedence over inactive account`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(status = AccountStatus.SUSPENDED))
        `when`(sessions.findByIdForUpdate(SESSION_ID))
            .thenReturn(
                session(
                    digest = null,
                    revokedAt = NOW.minusSeconds(1),
                    reason = AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN,
                    replacedBy = UUID.randomUUID(),
                ),
            )

        assertThat(service.refresh(preparedRefresh())).isEqualTo(BrowserRefreshOutcome.SessionReplaced)

        verifyNoInteractions(secrets, issuer, memberships)
        verify(sessions, never()).update(anyUpdate())
    }

    @Test
    fun `inactive account takes precedence over other revoked session without changing session`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(status = AccountStatus.SUSPENDED))
        `when`(sessions.findByIdForUpdate(SESSION_ID))
            .thenReturn(
                session(
                    digest = null,
                    revokedAt = NOW.minusSeconds(1),
                    reason = AccountLoginSessionRevokeReason.USER_LOGOUT,
                ),
            )

        assertThat(service.refresh(preparedRefresh())).isEqualTo(BrowserRefreshOutcome.AccountNotActive)

        verifyNoInteractions(secrets, issuer, memberships)
        verify(sessions, never()).update(anyUpdate())
    }

    @Test
    fun `logout with mismatched digest keeps active session unchanged`() {
        `when`(secrets.matchesRefreshTokenDigest(SUBMITTED_DIGEST, STORED_DIGEST)).thenReturn(false)

        service.logout(preparedLogout())

        verify(sessions, never()).update(anyUpdate())
    }

    @Test
    fun `logout with matching digest revokes only after account then session locks`() {
        `when`(secrets.matchesRefreshTokenDigest(SUBMITTED_DIGEST, STORED_DIGEST)).thenReturn(true)

        service.logout(preparedLogout())

        inOrder(accounts, sessions).apply {
            verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            verify(sessions).findByIdForUpdate(SESSION_ID)
        }
        val update = captureUpdate()
        assertThat(update.refreshTokenDigest).isNull()
        assertThat(update.revokedAt).isEqualTo(NOW)
        assertThat(update.revokeReason).isEqualTo(AccountLoginSessionRevokeReason.USER_LOGOUT)
        assertThat(update.replacedBySessionId).isNull()
    }

    /** token A로 1분 전에 로그인한 세션에서 시작해 저장한 변경을 다음 조회에 그대로 돌려준다. */
    private fun keepSessionUpdates() {
        var stored = session(digest = "A")
        `when`(sessions.findByIdForUpdate(SESSION_ID)).thenAnswer { stored }
        `when`(sessions.update(anyUpdate())).thenAnswer {
            val update = it.getArgument<AccountLoginSessionUpdateCommand>(0)
            stored =
                stored.copy(
                    refreshTokenDigest = update.refreshTokenDigest,
                    lastRefreshedAt = update.lastRefreshedAt,
                    revokedAt = update.revokedAt,
                    revokeReason = update.revokeReason,
                )
            true
        }
        listOf("A", "B", "C").forEach { `when`(secrets.matchesRefreshTokenDigest(it, it)).thenReturn(true) }
    }

    private fun refreshOf(
        token: String,
        next: String,
    ) = PreparedRefresh(ACCOUNT_ID, token, ParsedRefreshToken(SESSION_ID, token), GeneratedRefreshToken(SESSION_ID, next, next))

    private fun preparedRefresh(): PreparedRefresh =
        PreparedRefresh(
            ACCOUNT_ID,
            RAW_SUBMITTED,
            ParsedRefreshToken(SESSION_ID, SUBMITTED_DIGEST),
            GeneratedRefreshToken(SESSION_ID, RAW_REPLACEMENT, REPLACEMENT_DIGEST),
        )

    private fun preparedLogout(): PreparedLogout =
        PreparedLogout(
            ACCOUNT_ID,
            ParsedRefreshToken(SESSION_ID, SUBMITTED_DIGEST),
            GeneratedRefreshToken(SESSION_ID, RAW_REPLACEMENT, REPLACEMENT_DIGEST),
        )

    private fun account(status: AccountStatus = AccountStatus.ACTIVE): AccountRecord =
        AccountRecord(
            id = ACCOUNT_ID,
            email = Email.of("user@example.com"),
            name = null,
            mobilePhone = null,
            profileImageUrl = null,
            emailVerifiedAt = NOW.minusDays(1),
            twoFactorEnabled = false,
            status = status,
            createdAt = NOW.minusDays(1),
            updatedAt = NOW.minusDays(1),
            deletedAt = null,
        )

    private fun membership(preset: CompanyPermissionPreset) =
        CompanyMembershipRecord(
            1L,
            ACCOUNT_ID,
            7L,
            2L,
            "사원",
            CompanyPositionType.CUSTOM,
            CompanyPermissionPresetRegistry.permissionsFor(preset),
            1L,
            CompanyMembershipStatus.ACTIVE,
            NOW,
            null,
            null,
            NOW,
            NOW,
        )

    private fun session(
        accountId: Long = ACCOUNT_ID,
        digest: String? = STORED_DIGEST,
        refreshExpiresAt: OffsetDateTime = ABSOLUTE_EXPIRY,
        lastRefreshedAt: OffsetDateTime = NOW.minusMinutes(1),
        revokedAt: OffsetDateTime? = null,
        reason: AccountLoginSessionRevokeReason? = null,
        replacedBy: UUID? = null,
    ): AccountLoginSessionRecord =
        AccountLoginSessionRecord(
            id = SESSION_ID,
            accountId = accountId,
            clientType = AuthClientType.WEB,
            refreshTokenDigest = digest,
            refreshExpiresAt = refreshExpiresAt,
            lastRefreshedAt = lastRefreshedAt,
            revokedAt = revokedAt,
            revokeReason = reason,
            replacedBySessionId = replacedBy,
            createdAt = NOW.minusDays(1),
            updatedAt = NOW.minusMinutes(1),
        )

    private fun captureUpdate(): AccountLoginSessionUpdateCommand {
        val captor = ArgumentCaptor.forClass(AccountLoginSessionUpdateCommand::class.java)
        verify(sessions).update(captor.capture() ?: fallbackUpdate())
        return captor.value
    }

    private fun fallbackUpdate(): AccountLoginSessionUpdateCommand =
        AccountLoginSessionUpdateCommand(SESSION_ID, null, NOW, null, null, null, NOW)

    private fun anyUpdate(): AccountLoginSessionUpdateCommand {
        org.mockito.ArgumentMatchers.any<AccountLoginSessionUpdateCommand>()
        return AccountLoginSessionUpdateCommand(SESSION_ID, null, NOW, null, null, null, NOW)
    }

    private fun anyAccessIssue(): AccessTokenIssueCommand {
        org.mockito.ArgumentMatchers.any<AccessTokenIssueCommand>()
        return AccessTokenIssueCommand(ACCOUNT_ID, SESSION_ID, NOW)
    }

    private companion object {
        const val ACCOUNT_ID = 7L
        const val STORED_DIGEST = "stored-digest"
        const val SUBMITTED_DIGEST = "submitted-digest"
        const val REPLACEMENT_DIGEST = "replacement-digest"
        const val ACCESS_TOKEN = "signed.access.jwt"
        const val RAW_SUBMITTED =
            "00000000-0000-0000-0000-000000000001.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        const val RAW_REPLACEMENT =
            "00000000-0000-0000-0000-000000000001.BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-10T00:01:00Z")
        val ABSOLUTE_EXPIRY: OffsetDateTime = NOW.plusDays(6)
    }
}
