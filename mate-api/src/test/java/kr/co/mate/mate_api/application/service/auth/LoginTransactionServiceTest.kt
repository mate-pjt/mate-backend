package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.IssuedAccessToken
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.config.properties.RateLimitProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class LoginTransactionServiceTest {
    private val accountPort = mock(AccountPort::class.java)
    private val sessionPort = mock(AccountLoginSessionPort::class.java)
    private val issuer = mock(AccessTokenIssuerPort::class.java)
    private val rateLimits = mock(AuthRateLimitService::class.java)
    private val membershipPort = mock(CompanyMembershipPort::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-08-10T12:00:00Z"), ZoneOffset.UTC)
    private val service =
        LoginTransactionService(accountPort, sessionPort, issuer, rateLimits, membershipPort, properties(), clock)

    @Test
    fun `successful login replaces active session then issues jwt resets only combined counter and reads membership`() {
        val prepared = prepared()
        val existing = existingSession(refreshExpiresAt = NOW.plusDays(1))
        val membership = membership()
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(sessionPort.findUnrevokedByAccountAndClientForUpdate(ACCOUNT_ID, AuthClientType.WEB)).thenReturn(existing)
        `when`(sessionPort.update(anySessionUpdate())).thenReturn(true)
        `when`(issuer.issue(anyAccessCommand())).thenReturn(IssuedAccessToken("access.jwt", NOW.plusMinutes(30)))
        `when`(membershipPort.findActiveByAccountId(ACCOUNT_ID)).thenReturn(membership)

        val outcome = service.login(prepared) as LoginTransactionOutcome.Succeeded

        val update = captureSessionUpdate()
        assertThat(update.revokeReason).isEqualTo(AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN)
        assertThat(update.replacedBySessionId).isEqualTo(prepared.sessionId)
        assertThat(update.refreshTokenDigest).isNull()
        val inserted = captureSessionInsert()
        assertThat(inserted.createdAt).isEqualTo(NOW)
        assertThat(inserted.lastRefreshedAt).isEqualTo(NOW)
        assertThat(inserted.refreshExpiresAt).isEqualTo(NOW.plusDays(7))
        assertThat(outcome.result.companyMembership?.companyId).isEqualTo(membership.companyId)
        assertThat(outcome.result.companyMembership?.role).isEqualTo(CompanyRole.ADMIN)
        inOrder(accountPort, sessionPort, issuer, rateLimits, membershipPort).apply {
            verify(accountPort).findByIdForUpdate(ACCOUNT_ID)
            verify(sessionPort).findUnrevokedByAccountAndClientForUpdate(ACCOUNT_ID, AuthClientType.WEB)
            verify(sessionPort).update(anySessionUpdate())
            verify(sessionPort).insert(anySessionInsert())
            verify(issuer).issue(anyAccessCommand())
            verify(rateLimits).resetEmailIpLoginFailures(EMAIL, CLIENT_IP, NOW)
            verify(membershipPort).findActiveByAccountId(ACCOUNT_ID)
        }
        assertThat(prepared.toString()).doesNotContain("snapshot-hash", "refresh-digest", CLIENT_IP)
    }

    @Test
    fun `transaction clock is read only after account lock serializes concurrent logins`() {
        val orderingClock = mock(Clock::class.java)
        `when`(orderingClock.instant()).thenReturn(Instant.parse("2026-08-10T12:00:00Z"))
        `when`(orderingClock.zone).thenReturn(ZoneOffset.UTC)
        val orderedService =
            LoginTransactionService(
                accountPort,
                sessionPort,
                issuer,
                rateLimits,
                membershipPort,
                properties(),
                orderingClock,
            )
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(sessionPort.findUnrevokedByAccountAndClientForUpdate(ACCOUNT_ID, AuthClientType.WEB)).thenReturn(null)
        `when`(issuer.issue(anyAccessCommand())).thenReturn(IssuedAccessToken("access.jwt", NOW.plusMinutes(30)))

        assertThat(orderedService.login(prepared())).isInstanceOf(LoginTransactionOutcome.Succeeded::class.java)

        inOrder(accountPort, orderingClock).apply {
            verify(accountPort).findByIdForUpdate(ACCOUNT_ID)
            verify(orderingClock).instant()
        }
    }

    @Test
    fun `absolute expired session is revoked without replacement id`() {
        val prepared = prepared()
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(sessionPort.findUnrevokedByAccountAndClientForUpdate(ACCOUNT_ID, AuthClientType.WEB))
            .thenReturn(existingSession(refreshExpiresAt = NOW))
        `when`(sessionPort.update(anySessionUpdate())).thenReturn(true)
        `when`(issuer.issue(anyAccessCommand())).thenReturn(IssuedAccessToken("access.jwt", NOW.plusMinutes(30)))

        assertThat(service.login(prepared)).isInstanceOf(LoginTransactionOutcome.Succeeded::class.java)

        val update = captureSessionUpdate()
        assertThat(update.revokeReason).isEqualTo(AccountLoginSessionRevokeReason.REFRESH_TOKEN_EXPIRED)
        assertThat(update.replacedBySessionId).isNull()
    }

    @Test
    fun `missing deleted or changed account returns credential stale without session changes`() {
        listOf(
            null,
            account(deletedAt = NOW.minusSeconds(1)),
            account(passwordHash = "changed-hash"),
        ).forEach { lockedAccount ->
            resetMocks()
            `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(lockedAccount)

            assertThat(service.login(prepared())).isEqualTo(LoginTransactionOutcome.CredentialStale)

            verifyNoInteractions(sessionPort, issuer, rateLimits, membershipPort)
        }
    }

    @Test
    fun `inactive account with unchanged hash returns 403 outcome without counter or session changes`() {
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(status = AccountStatus.SUSPENDED))

        assertThat(service.login(prepared())).isEqualTo(LoginTransactionOutcome.AccountNotActive)

        verifyNoInteractions(sessionPort, issuer, rateLimits, membershipPort)
    }

    @Test
    fun `inconsistent active membership fails as internal error after all transactional writes`() {
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(sessionPort.findUnrevokedByAccountAndClientForUpdate(ACCOUNT_ID, AuthClientType.WEB)).thenReturn(null)
        `when`(issuer.issue(anyAccessCommand())).thenReturn(IssuedAccessToken("access.jwt", NOW.plusMinutes(30)))
        `when`(membershipPort.findActiveByAccountId(ACCOUNT_ID)).thenReturn(membership(accountId = ACCOUNT_ID + 1))

        assertThatThrownBy { service.login(prepared()) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
        verify(rateLimits).resetEmailIpLoginFailures(EMAIL, CLIENT_IP, NOW)
    }

    private fun resetMocks() {
        org.mockito.Mockito.reset(accountPort, sessionPort, issuer, rateLimits, membershipPort)
    }

    private fun captureSessionUpdate(): AccountLoginSessionUpdateCommand {
        val invocation = mockingDetails(sessionPort).invocations.single { it.method.name == "update" }
        return invocation.getArgument(0)
    }

    private fun captureSessionInsert(): AccountLoginSessionInsertCommand {
        val invocation = mockingDetails(sessionPort).invocations.single { it.method.name == "insert" }
        return invocation.getArgument(0)
    }

    private fun prepared(): PreparedLogin {
        val sessionId = UUID.fromString("00000000-0000-0000-0000-000000000222")
        return PreparedLogin(
            accountId = ACCOUNT_ID,
            email = EMAIL,
            passwordHashSnapshot = "snapshot-hash",
            clientIp = CLIENT_IP,
            sessionId = sessionId,
            refreshToken = GeneratedRefreshToken(sessionId, "$sessionId.${"R".repeat(43)}", "refresh-digest"),
        )
    }

    private fun account(
        passwordHash: String = "snapshot-hash",
        status: AccountStatus = AccountStatus.ACTIVE,
        deletedAt: OffsetDateTime? = null,
    ) = AccountRecord(
        id = ACCOUNT_ID,
        email = EMAIL,
        passwordHash = passwordHash,
        name = null,
        mobilePhone = null,
        profileImageUrl = null,
        emailVerifiedAt = NOW.minusDays(1),
        twoFactorEnabled = false,
        status = status,
        createdAt = NOW.minusDays(1),
        updatedAt = NOW.minusDays(1),
        deletedAt = deletedAt,
    )

    private fun existingSession(refreshExpiresAt: OffsetDateTime): AccountLoginSessionRecord =
        AccountLoginSessionRecord(
            id = UUID.fromString("00000000-0000-0000-0000-000000000111"),
            accountId = ACCOUNT_ID,
            clientType = AuthClientType.WEB,
            refreshTokenDigest = "old-digest",
            refreshExpiresAt = refreshExpiresAt,
            lastRefreshedAt = NOW.minusDays(1),
            revokedAt = null,
            revokeReason = null,
            replacedBySessionId = null,
            createdAt = NOW.minusDays(2),
            updatedAt = NOW.minusDays(1),
        )

    private fun membership(accountId: Long = ACCOUNT_ID): CompanyMembershipRecord =
        CompanyMembershipRecord(
            id = 1L,
            accountId = accountId,
            companyId = 77L,
            role = CompanyRole.ADMIN,
            jobTitle = null,
            department = null,
            status = CompanyMembershipStatus.ACTIVE,
            joinedAt = NOW.minusDays(1),
            endedAt = null,
            endedByAccountId = null,
            createdAt = NOW.minusDays(1),
            updatedAt = NOW.minusDays(1),
        )

    private fun properties() =
        AuthenticationProperties(
            Duration.ofMinutes(3),
            Duration.ofMinutes(10),
            Duration.ofSeconds(60),
            KEY_A,
            KEY_B,
            "test@mate.local",
            RateLimitProperties(5, 10, 30, 100, 50, Duration.ofMinutes(10), 5, 50, Duration.ofMinutes(15)),
        )

    private fun anySessionUpdate(): AccountLoginSessionUpdateCommand {
        any<AccountLoginSessionUpdateCommand>()
        return AccountLoginSessionUpdateCommand(UUID.randomUUID(), null, NOW, NOW, null, null, NOW)
    }

    private fun anySessionInsert(): AccountLoginSessionInsertCommand {
        any<AccountLoginSessionInsertCommand>()
        return AccountLoginSessionInsertCommand(
            UUID.randomUUID(),
            ACCOUNT_ID,
            AuthClientType.WEB,
            "digest",
            NOW.plusDays(7),
            NOW,
            null,
            null,
            null,
            NOW,
        )
    }

    private fun anyAccessCommand(): AccessTokenIssueCommand {
        any<AccessTokenIssueCommand>()
        return AccessTokenIssueCommand(ACCOUNT_ID, UUID.randomUUID(), NOW)
    }

    private companion object {
        const val ACCOUNT_ID = 123L
        val EMAIL: Email = Email.of("login@example.com")
        const val CLIENT_IP = "127.0.0.1"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-10T12:00:00Z")
        const val KEY_A = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        const val KEY_B = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8="
    }
}
