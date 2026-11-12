package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.IssuedAccessToken
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.service.auth.oauth.OAuthFrontendOriginPolicy
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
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

class InitialBrowserSessionCompletionTransactionServiceTest {
    private val authorizations = mock(OAuthAuthorizationTransactionPort::class.java)
    private val accounts = mock(AccountPort::class.java)
    private val oauthSecrets = mock(OAuthSecretPort::class.java)
    private val issuer = mock(BrowserLoginSessionIssuer::class.java)
    private val accessTokens = mock(AccessTokenIssuerPort::class.java)
    private val memberships = mock(CompanyMembershipQueryPort::class.java)
    private val clock = mock(Clock::class.java)
    private val allowedOrigins = mutableListOf(ORIGIN, OTHER_ORIGIN)
    private val service =
        InitialBrowserSessionCompletionTransactionService(
            authorizations,
            accounts,
            oauthSecrets,
            issuer,
            accessTokens,
            memberships,
            OAuthFrontendOriginPolicy(AuthenticationHttpProperties(ORIGIN, true, true, allowedFrontendOrigins = allowedOrigins)),
            clock,
        )

    @BeforeEach
    fun setUp() {
        `when`(clock.zone).thenReturn(ZoneOffset.UTC)
        `when`(clock.instant()).thenReturn(NOW.toInstant())
        `when`(authorizations.findByIdForUpdate(FLOW_ID)).thenReturn(authorization())
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(oauthSecrets.matchesDigest("submitted-digest", "stored-digest")).thenReturn(true)
        `when`(authorizations.consumeSessionCompletion(FLOW_ID, NOW)).thenReturn(true)
        `when`(issuer.issue(ACCOUNT_ID, SESSION_ID, TOKEN, NOW))
            .thenReturn(BrowserLoginSessionIssueResult(SESSION_ID, TOKEN, NOW.plusDays(7), null))
        `when`(accessTokens.issue(AccessTokenIssueCommand(ACCOUNT_ID, SESSION_ID, NOW)))
            .thenReturn(IssuedAccessToken("signed.access.jwt", NOW.plusMinutes(30)))
    }

    @Test
    fun `valid attempt is consumed with fresh session after OAuth then account locks`() {
        val outcome = service.complete(prepared())
        assertThat(outcome.authentication.nickname).isEqualTo("사용자")
        assertThat(outcome.authentication.loginSessionId).isEqualTo(SESSION_ID)
        assertThat(outcome.authentication.refreshToken.value).isEqualTo(TOKEN.value)
        inOrder(authorizations, accounts, issuer).apply {
            verify(authorizations).findByIdForUpdate(FLOW_ID)
            verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            verify(authorizations).consumeSessionCompletion(FLOW_ID, NOW)
            verify(issuer).issue(ACCOUNT_ID, SESSION_ID, TOKEN, NOW)
        }
    }

    @Test
    fun `used attempt cannot issue another session`() {
        `when`(authorizations.findByIdForUpdate(FLOW_ID)).thenReturn(authorization(consumedAt = NOW))
        assertError(AuthenticationErrorCode.SESSION_INVALID) { service.complete(prepared()) }
        verifyNoInteractions(accounts, issuer, accessTokens, memberships)
    }

    @Test
    fun `unauthenticated or signup attempt cannot issue an existing member session`() {
        `when`(authorizations.findByIdForUpdate(FLOW_ID)).thenReturn(authorization(accountId = null))
        assertError(AuthenticationErrorCode.SESSION_INVALID) { service.complete(prepared()) }
        verifyNoInteractions(accounts, issuer, accessTokens)
    }

    @Test
    fun `mismatched cookie cannot consume or replace a session`() {
        `when`(oauthSecrets.matchesDigest("submitted-digest", "stored-digest")).thenReturn(false)
        assertError(AuthenticationErrorCode.SESSION_INVALID) { service.complete(prepared()) }
        verify(authorizations, never()).consumeSessionCompletion(FLOW_ID, NOW)
        verifyNoInteractions(accounts, issuer, accessTokens)
    }

    @Test
    fun `another allowed frontend cannot complete this attempt`() {
        assertError(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN) { service.complete(prepared(OTHER_ORIGIN)) }
        verifyNoInteractions(accounts, issuer, accessTokens)
    }

    @Test
    fun `origin removed after Google callback cannot complete`() {
        allowedOrigins.remove(ORIGIN)
        assertError(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN) { service.complete(prepared()) }
        verifyNoInteractions(accounts, issuer, accessTokens)
    }

    @Test
    fun `completion expiry boundary rejects without issuing a session`() {
        `when`(authorizations.findByIdForUpdate(FLOW_ID)).thenReturn(authorization(expiresAt = NOW))
        assertError(AuthenticationErrorCode.SESSION_INVALID) { service.complete(prepared()) }
        verifyNoInteractions(accounts, issuer, accessTokens)
    }

    @Test
    fun `expiry while waiting for account lock rejects before consuming attempt`() {
        `when`(clock.instant()).thenReturn(NOW.toInstant(), NOW.plusMinutes(5).toInstant())
        assertError(AuthenticationErrorCode.SESSION_INVALID) { service.complete(prepared()) }
        verify(authorizations, never()).consumeSessionCompletion(FLOW_ID, NOW.plusMinutes(5))
        verifyNoInteractions(issuer, accessTokens)
    }

    @Test
    fun `inactive member cannot consume attempt or replace session`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(AccountStatus.SUSPENDED))
        assertError(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE) { service.complete(prepared()) }
        verifyNoInteractions(issuer, accessTokens)
    }

    @Test
    fun `failed conditional consume prevents session issuance`() {
        `when`(authorizations.consumeSessionCompletion(FLOW_ID, NOW)).thenReturn(false)
        assertError(AuthenticationErrorCode.SESSION_INVALID) { service.complete(prepared()) }
        verifyNoInteractions(issuer, accessTokens)
    }

    @Test
    fun `completion response calculates role from stored permissions`() {
        `when`(memberships.findActiveByAccountId(ACCOUNT_ID)).thenReturn(
            CompanyMembershipRecord(
                1L,
                ACCOUNT_ID,
                7L,
                2L,
                "사원",
                CompanyPositionType.CUSTOM,
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                1L,
                CompanyMembershipStatus.ACTIVE,
                NOW,
                null,
                null,
                NOW,
                NOW,
            ),
        )
        assertThat(
            service
                .complete(prepared())
                .authentication.companyMembership
                ?.role,
        ).isEqualTo(CompanyRole.VIEWER)
    }

    private fun prepared(origin: String = ORIGIN) = PreparedInitialBrowserSessionCompletion(FLOW_ID, origin, "submitted-digest", TOKEN)

    private fun authorization(
        accountId: Long? = ACCOUNT_ID,
        expiresAt: OffsetDateTime = NOW.plusMinutes(5),
        consumedAt: OffsetDateTime? = null,
    ) = OAuthAuthorizationRecord(
        FLOW_ID,
        SocialAuthProvider.GOOGLE,
        "state",
        "stored-digest",
        "nonce",
        null,
        "/bids",
        ORIGIN,
        OAuthAuthorizationStatus.COMPLETED,
        NOW.minusMinutes(1),
        NOW.plusMinutes(4),
        NOW.minusSeconds(10),
        NOW,
        null,
        accountId,
        expiresAt,
        consumedAt,
    )

    private fun account(status: AccountStatus = AccountStatus.ACTIVE) =
        AccountRecord(
            ACCOUNT_ID,
            Email.of("user@example.com"),
            "사용자",
            null,
            null,
            NOW.minusDays(1),
            false,
            status,
            NOW.minusDays(1),
            NOW.minusDays(1),
            null,
        )

    private fun assertError(
        expected: AuthenticationErrorCode,
        block: () -> Unit,
    ) {
        assertThat(assertThrows<MateException>(block).errorCode).isEqualTo(expected)
    }

    private companion object {
        const val ACCOUNT_ID = 7L
        const val ORIGIN = "https://mate.example"
        const val OTHER_ORIGIN = "https://local.mate.example:3000"
        val FLOW_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000234")
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        val TOKEN = GeneratedRefreshToken(SESSION_ID, "$SESSION_ID.${"R".repeat(43)}", "refresh-digest")
    }
}
