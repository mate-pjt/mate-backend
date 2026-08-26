package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityAuthenticationCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityRecord
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionRecord
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssueResult
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssuer
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class GoogleOAuthLoginTransactionServiceTest {
    private val authorizationPort = mock(OAuthAuthorizationTransactionPort::class.java)
    private val identityPort = mock(SocialIdentityPort::class.java)
    private val accountPort = mock(AccountPort::class.java)
    private val sessionIssuer = mock(BrowserLoginSessionIssuer::class.java)
    private val socialSignupPort = mock(SocialSignupTransactionPort::class.java)
    private val properties = mock(kr.co.mate.mate_api.global.config.properties.AuthenticationProperties::class.java)
    private val service =
        GoogleOAuthLoginTransactionService(
            authorizationPort,
            identityPort,
            accountPort,
            sessionIssuer,
            socialSignupPort,
            properties,
            Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
        )

    init {
        `when`(properties.socialSignupValidity).thenReturn(Duration.ofMinutes(15))
    }

    @Test
    fun `existing provider subject locks active account and atomically completes session and identity timestamp`() {
        val identity = identity()
        val stalePending = signupRecord()
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(socialSignupPort.findPendingByProviderAndSubjectForUpdate(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(stalePending)
        `when`(
            socialSignupPort.markReplaced(
                stalePending.id,
                kr.co.mate.mate_api.domain.auth.enums.SocialSignupFailureReason.REPLACED_BY_NEW_AUTHORIZATION,
                NOW,
            ),
        ).thenReturn(true)
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(identity)
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(sessionIssuer.issue(ACCOUNT_ID, SESSION_ID, REFRESH_TOKEN, NOW)).thenReturn(SESSION_RESULT)
        `when`(identityPort.updateAfterAuthentication(SocialIdentityAuthenticationCommand(identity.id, NOW, null))).thenReturn(true)
        `when`(authorizationPort.markCompleted(TRANSACTION_ID, NOW)).thenReturn(true)

        val outcome =
            service.complete(TRANSACTION_ID, googleIdentity(verifiedEmail = null), SESSION_ID, REFRESH_TOKEN, SIGNUP_ID, "signup-digest")

        assertThat(outcome).isEqualTo(GoogleOAuthLoginTransactionOutcome.ExistingAccount(ACCOUNT_ID, SESSION_RESULT))
        inOrder(authorizationPort, socialSignupPort, identityPort, accountPort, sessionIssuer).apply {
            verify(authorizationPort).findByIdForUpdate(TRANSACTION_ID)
            verify(socialSignupPort).findPendingByProviderAndSubjectForUpdate(SocialAuthProvider.GOOGLE, SUBJECT)
            verify(socialSignupPort).markReplaced(
                stalePending.id,
                kr.co.mate.mate_api.domain.auth.enums.SocialSignupFailureReason.REPLACED_BY_NEW_AUTHORIZATION,
                NOW,
            )
            verify(identityPort).findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)
            verify(accountPort).findByIdForUpdate(ACCOUNT_ID)
            verify(sessionIssuer).issue(ACCOUNT_ID, SESSION_ID, REFRESH_TOKEN, NOW)
            verify(identityPort).updateAfterAuthentication(SocialIdentityAuthenticationCommand(identity.id, NOW, null))
            verify(authorizationPort).markCompleted(TRANSACTION_ID, NOW)
        }
    }

    @Test
    fun `missing identity completes OAuth as new account without touching account or session`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(null)
        `when`(socialSignupPort.insertIfAbsent(anySignupInsert())).thenReturn(signupRecord())
        `when`(authorizationPort.markCompleted(TRANSACTION_ID, NOW)).thenReturn(true)

        val outcome = service.complete(TRANSACTION_ID, googleIdentity(), SESSION_ID, REFRESH_TOKEN, SIGNUP_ID, "signup-digest")

        assertThat(outcome).isEqualTo(GoogleOAuthLoginTransactionOutcome.NewAccount(NOW.plusMinutes(15)))
        verifyNoInteractions(accountPort, sessionIssuer)
        verify(identityPort, never()).updateAfterAuthentication(anyIdentityAuthentication())
    }

    @Test
    fun `inactive linked account terminates OAuth without issuing session`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(identity())
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(AccountStatus.SUSPENDED))
        `when`(authorizationPort.markFailed(TRANSACTION_ID, NOW)).thenReturn(true)

        val outcome = service.complete(TRANSACTION_ID, googleIdentity(), SESSION_ID, REFRESH_TOKEN, SIGNUP_ID, "signup-digest")

        assertThat(outcome).isEqualTo(GoogleOAuthLoginTransactionOutcome.AccountNotActive)
        verifyNoInteractions(sessionIssuer)
        verify(identityPort, never()).updateAfterAuthentication(anyIdentityAuthentication())
    }

    @Test
    fun `new subject without verified email fails authorization without creating a ticket`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(null)
        `when`(authorizationPort.markFailed(TRANSACTION_ID, NOW)).thenReturn(true)

        val outcome = service.complete(TRANSACTION_ID, googleIdentity(null), SESSION_ID, REFRESH_TOKEN, SIGNUP_ID, "signup-digest")

        assertThat(outcome).isEqualTo(GoogleOAuthLoginTransactionOutcome.VerifiedEmailRequired)
        verify(socialSignupPort, never()).insertIfAbsent(anySignupInsert())
    }

    @Test
    fun `new subject stores only bounded HTTPS profile data and reports ticket conflict`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(null)
        `when`(socialSignupPort.insertIfAbsent(anySignupInsert())).thenReturn(null)
        `when`(authorizationPort.markFailed(TRANSACTION_ID, NOW)).thenReturn(true)
        val identity =
            GoogleOAuthIdentity(
                SUBJECT,
                Email.of("snapshot@example.com"),
                "  Mate User  ",
                "https://images.example/avatar.png",
            )

        val outcome = service.complete(TRANSACTION_ID, identity, SESSION_ID, REFRESH_TOKEN, SIGNUP_ID, "signup-digest")

        assertThat(outcome).isEqualTo(GoogleOAuthLoginTransactionOutcome.SignupTicketConflict)
        val inserted = capturedSignupInsert()
        assertThat(inserted.suggestedName).isEqualTo("Mate User")
        assertThat(inserted.profileImageUrl).isEqualTo("https://images.example/avatar.png")
    }

    @Test
    fun `non HTTPS and controlled profile data are discarded from signup ticket`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(null)
        `when`(socialSignupPort.insertIfAbsent(anySignupInsert())).thenReturn(signupRecord())
        `when`(authorizationPort.markCompleted(TRANSACTION_ID, NOW)).thenReturn(true)
        val identity =
            GoogleOAuthIdentity(
                SUBJECT,
                Email.of("snapshot@example.com"),
                "invalid\nname",
                "http://images.example/avatar.png",
            )

        service.complete(TRANSACTION_ID, identity, SESSION_ID, REFRESH_TOKEN, SIGNUP_ID, "signup-digest")

        val inserted = capturedSignupInsert()
        assertThat(inserted.suggestedName).isNull()
        assertThat(inserted.profileImageUrl).isNull()
    }

    @Test
    fun `failure to replace stale pending signup aborts before identity lookup`() {
        val stalePending = signupRecord()
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(socialSignupPort.findPendingByProviderAndSubjectForUpdate(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(stalePending)
        `when`(
            socialSignupPort.markReplaced(
                stalePending.id,
                kr.co.mate.mate_api.domain.auth.enums.SocialSignupFailureReason.REPLACED_BY_NEW_AUTHORIZATION,
                NOW,
            ),
        ).thenReturn(false)

        assertInternalError {
            service.complete(TRANSACTION_ID, googleIdentity(), SESSION_ID, REFRESH_TOKEN, SIGNUP_ID, "signup-digest")
        }
        verifyNoInteractions(identityPort)
    }

    @Test
    fun `identity timestamp persistence failure aborts authorization completion`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(identity())
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(sessionIssuer.issue(ACCOUNT_ID, SESSION_ID, REFRESH_TOKEN, NOW)).thenReturn(SESSION_RESULT)
        `when`(
            identityPort.updateAfterAuthentication(
                SocialIdentityAuthenticationCommand(1L, NOW, Email.of("snapshot@example.com")),
            ),
        ).thenReturn(false)

        assertInternalError {
            service.complete(TRANSACTION_ID, googleIdentity(), SESSION_ID, REFRESH_TOKEN, SIGNUP_ID, "signup-digest")
        }
        verify(authorizationPort, never()).markCompleted(TRANSACTION_ID, NOW)
    }

    private fun capturedSignupInsert(): SocialSignupTransactionInsertCommand =
        org.mockito.Mockito
            .mockingDetails(socialSignupPort)
            .invocations
            .single { it.method.name == "insertIfAbsent" }
            .getArgument(0)

    private fun assertInternalError(block: () -> Unit) {
        val error = assertThrows<MateException>(block)
        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    private fun authorization() =
        OAuthAuthorizationRecord(
            id = TRANSACTION_ID,
            provider = SocialAuthProvider.GOOGLE,
            stateDigest = "state-digest",
            browserBindingDigest = "browser-digest",
            nonceDigest = "nonce-digest",
            encryptedPkceVerifier = null,
            returnTo = "/bids",
            status = OAuthAuthorizationStatus.CLAIMED,
            issuedAt = NOW.minusMinutes(1),
            expiresAt = NOW.plusMinutes(4),
            claimedAt = NOW.minusSeconds(5),
            completedAt = null,
            failedAt = null,
        )

    private fun identity() =
        SocialIdentityRecord(
            1L,
            ACCOUNT_ID,
            SocialAuthProvider.GOOGLE,
            SUBJECT,
            NOW.minusDays(1),
            NOW.minusDays(1),
            Email.of("old@example.com"),
            NOW.minusDays(1),
        )

    private fun googleIdentity(verifiedEmail: Email? = Email.of("snapshot@example.com")) =
        GoogleOAuthIdentity(SUBJECT, verifiedEmail, "Mate User", null)

    private fun signupRecord() =
        SocialSignupTransactionRecord(
            SIGNUP_ID,
            SocialAuthProvider.GOOGLE,
            SUBJECT,
            "signup-digest",
            Email.of("snapshot@example.com"),
            "Mate User",
            null,
            "/bids",
            SocialSignupStatus.PENDING,
            null,
            NOW,
            NOW.plusMinutes(15),
            null,
            null,
        )

    private fun account(status: AccountStatus = AccountStatus.ACTIVE) =
        AccountRecord(
            id = ACCOUNT_ID,
            email = Email.of("stored-signup-snapshot@example.com"),
            name = "Mate User",
            mobilePhone = null,
            profileImageUrl = null,
            emailVerifiedAt = NOW.minusDays(1),
            twoFactorEnabled = false,
            status = status,
            createdAt = NOW.minusDays(1),
            updatedAt = NOW.minusDays(1),
            deletedAt = null,
        )

    private fun anyIdentityAuthentication(): SocialIdentityAuthenticationCommand {
        any<SocialIdentityAuthenticationCommand>()
        return SocialIdentityAuthenticationCommand(1L, NOW, null)
    }

    private fun anySignupInsert(): SocialSignupTransactionInsertCommand {
        any<SocialSignupTransactionInsertCommand>()
        return SocialSignupTransactionInsertCommand(
            SIGNUP_ID,
            SocialAuthProvider.GOOGLE,
            SUBJECT,
            "signup-digest",
            Email.of("snapshot@example.com"),
            null,
            null,
            "/bids",
            NOW,
            NOW.plusMinutes(15),
        )
    }

    private companion object {
        const val ACCOUNT_ID = 7L
        val TRANSACTION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000150")
        val SIGNUP_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000151")
        val SUBJECT: SocialSubject = SocialSubject.of("google-subject")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        val REFRESH_TOKEN = GeneratedRefreshToken(SESSION_ID, "$SESSION_ID.${"R".repeat(43)}", "refresh-digest")
        val SESSION_RESULT = BrowserLoginSessionIssueResult(SESSION_ID, REFRESH_TOKEN, NOW.plusDays(7), null)
    }
}
