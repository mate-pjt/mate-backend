package kr.co.mate.mate_api.application.service.auth.socialsignup

import kr.co.mate.mate_api.application.port.input.auth.socialsignup.AgreementAcceptanceCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementAcceptanceInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementAcceptancePort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermPort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermRecord
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.IssuedAccessToken
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionRecord
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssueResult
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssuer
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
import kr.co.mate.mate_api.domain.auth.vo.SocialSignupProfile
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class SocialSignupTransactionServiceTest {
    private val signupPort = mock(SocialSignupTransactionPort::class.java)
    private val termPort = mock(AgreementTermPort::class.java)
    private val acceptancePort = mock(AgreementAcceptancePort::class.java)
    private val accountPort = mock(AccountPort::class.java)
    private val identityPort = mock(SocialIdentityPort::class.java)
    private val sessionIssuer = mock(BrowserLoginSessionIssuer::class.java)
    private val tokenIssuer = mock(AccessTokenIssuerPort::class.java)
    private val oauthSecrets =
        mock(kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort::class.java).apply {
            `when`(matchesDigest("digest", "digest")).thenReturn(true)
        }
    private val policy =
        SocialSignupAttemptPolicy(
            oauthSecrets,
            kr.co.mate.mate_api.application.service.auth.oauth.OAuthFrontendOriginPolicy(
                kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties(
                    ORIGIN,
                    true,
                    true,
                    allowedFrontendOrigins = listOf(ORIGIN),
                ),
            ),
        )
    private val service = createService(FIXED_CLOCK)

    private fun createService(clock: Clock) =
        SocialSignupTransactionService(
            signupPort,
            termPort,
            acceptancePort,
            accountPort,
            identityPort,
            sessionIssuer,
            tokenIssuer,
            clock,
            policy,
        )

    @Test
    fun `complete locks ticket and writes account identity agreements session then consumes`() {
        `when`(signupPort.findByIdForUpdate(TICKET_ID)).thenReturn(ticket())
        `when`(termPort.findCurrentRequiredForShare()).thenReturn(TERMS)
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(null)
        `when`(accountPort.insert(anyAccountInsert())).thenReturn(account())
        `when`(identityPort.insertIfAbsent(anyIdentityInsert())).thenReturn(true)
        `when`(sessionIssuer.issue(1L, SESSION_ID, REFRESH, NOW)).thenReturn(SESSION)
        `when`(tokenIssuer.issue(anyAccessIssue())).thenReturn(IssuedAccessToken("access", NOW.plusMinutes(30)))
        `when`(signupPort.markConsumed(TICKET_ID, NOW)).thenReturn(true)

        val result = service.complete(prepared())

        assertThat(result.nickname).isEqualTo("가입자")
        assertThat(result.accountId).isEqualTo(1L)
        inOrder(signupPort, termPort, identityPort, accountPort, acceptancePort, sessionIssuer, tokenIssuer).apply {
            verify(signupPort).findByIdForUpdate(TICKET_ID)
            verify(termPort).findCurrentRequiredForShare()
            verify(identityPort).findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)
            verify(accountPort).insert(anyAccountInsert())
            verify(identityPort).insertIfAbsent(anyIdentityInsert())
            verify(acceptancePort).insertAll(anyAcceptanceList())
            verify(sessionIssuer).issue(1L, SESSION_ID, REFRESH, NOW)
            verify(tokenIssuer).issue(anyAccessIssue())
            verify(signupPort).markConsumed(TICKET_ID, NOW)
        }
        val identityCommand = ArgumentCaptor.forClass(SocialIdentityInsertCommand::class.java)
        verify(identityPort).insertIfAbsent(identityCommand.capture() ?: identityInsertPlaceholder())
        assertThat(identityCommand.value.verifiedEmail).isEqualTo(Email.of("verified@example.com"))
        assertThat(identityCommand.value.verifiedEmailAt).isEqualTo(NOW.minusMinutes(1))
    }

    @Test
    fun `stale agreement version rejects before any account write`() {
        `when`(signupPort.findByIdForUpdate(TICKET_ID)).thenReturn(ticket())
        `when`(termPort.findCurrentRequiredForShare()).thenReturn(TERMS)
        val stale = prepared(listOf(AgreementAcceptanceCommand(AgreementCode.TERMS_OF_SERVICE, "old")))

        assertThatThrownBy { service.complete(stale) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_AGREEMENT_MISMATCH)
            }
        verify(accountPort, never()).insert(anyAccountInsert())
    }

    @Test
    @DisplayName("가입 행 잠금을 얻을 때 기한에 도달했으면 약관 조회와 저장 전에 거절한다")
    fun complete_expiresWhileWaitingForSignupLock_rejectsBeforeWrites() {
        val clock = mock(Clock::class.java)
        `when`(clock.zone).thenReturn(ZoneOffset.UTC)
        `when`(clock.instant()).thenReturn(NOW.toInstant())
        `when`(signupPort.findByIdForUpdate(TICKET_ID)).thenAnswer {
            `when`(clock.instant()).thenReturn(NOW.plusMinutes(15).toInstant())
            ticket()
        }

        assertThatThrownBy { createService(clock).complete(prepared()) }
            .isInstanceOfSatisfying(SocialSignupTerminalException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_EXPIRED)
            }
        verifyNoInteractions(termPort, accountPort, identityPort, acceptancePort, sessionIssuer, tokenIssuer)
    }

    @Test
    @DisplayName("약관 잠금을 기다리는 동안 기한에 도달하면 가입 저장 전에 다시 거절한다")
    fun complete_expiresWhileWaitingForAgreementLock_rechecksBeforeWrites() {
        val clock = mock(Clock::class.java)
        `when`(clock.zone).thenReturn(ZoneOffset.UTC)
        `when`(clock.instant()).thenReturn(NOW.toInstant())
        `when`(signupPort.findByIdForUpdate(TICKET_ID)).thenReturn(ticket())
        `when`(termPort.findCurrentRequiredForShare()).thenAnswer {
            `when`(clock.instant()).thenReturn(NOW.plusMinutes(15).toInstant())
            TERMS
        }

        assertThatThrownBy { createService(clock).complete(prepared()) }
            .isInstanceOfSatisfying(SocialSignupTerminalException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_EXPIRED)
            }
        verifyNoInteractions(accountPort, acceptancePort, sessionIssuer, tokenIssuer)
    }

    private fun prepared(agreements: List<AgreementAcceptanceCommand> = TERMS.map { AgreementAcceptanceCommand(it.code, it.version) }) =
        PreparedSocialSignup(
            TICKET_ID,
            ORIGIN,
            "digest",
            SocialSignupProfile.of("가입자", null, null, NOW.toLocalDate()),
            agreements,
            SESSION_ID,
            REFRESH,
        )

    private fun ticket() =
        SocialSignupTransactionRecord(
            TICKET_ID,
            SocialAuthProvider.GOOGLE,
            SUBJECT,
            "digest",
            Email.of("verified@example.com"),
            "가입자",
            null,
            "/bids",
            "https://local.mate-bid.com:3000",
            SocialSignupStatus.PENDING,
            null,
            NOW.minusMinutes(1),
            NOW.plusMinutes(15),
            null,
            null,
        )

    private fun account() =
        AccountRecord(
            1L,
            Email.of("verified@example.com"),
            "가입자",
            null,
            null,
            NOW.minusMinutes(1),
            false,
            AccountStatus.ACTIVE,
            NOW,
            NOW,
            null,
        )

    private fun anyAccountInsert(): AccountInsertCommand {
        any<AccountInsertCommand>()
        return AccountInsertCommand(Email.of("fallback@example.com"), null, null, null, null, false, AccountStatus.ACTIVE, NOW)
    }

    private fun anyIdentityInsert(): SocialIdentityInsertCommand {
        any<SocialIdentityInsertCommand>()
        return identityInsertPlaceholder()
    }

    private fun identityInsertPlaceholder() =
        SocialIdentityInsertCommand(
            1L,
            SocialAuthProvider.GOOGLE,
            SUBJECT,
            NOW,
            Email.of("verified@example.com"),
            NOW,
        )

    private fun anyAccessIssue(): AccessTokenIssueCommand {
        any<AccessTokenIssueCommand>()
        return AccessTokenIssueCommand(1L, SESSION_ID, NOW)
    }

    private fun anyAcceptanceList(): List<AgreementAcceptanceInsertCommand> {
        any<List<AgreementAcceptanceInsertCommand>>()
        return emptyList()
    }

    private companion object {
        const val ORIGIN = "https://local.mate-bid.com:3000"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        val FIXED_CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC)
        val TICKET_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000150")
        val SUBJECT: SocialSubject = SocialSubject.of("google-subject")
        val REFRESH = GeneratedRefreshToken(SESSION_ID, "$SESSION_ID.${"R".repeat(43)}", "refresh-digest")
        val SESSION = BrowserLoginSessionIssueResult(SESSION_ID, REFRESH, NOW.plusDays(7), null)
        val TERMS = AgreementCode.entries.map { AgreementTermRecord(it, "v1", it.name, NOW.minusDays(1)) }
    }
}
