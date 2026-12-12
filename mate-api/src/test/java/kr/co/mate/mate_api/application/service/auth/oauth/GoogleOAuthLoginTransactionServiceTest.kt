package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthenticatedAccountCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityAuthenticationCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityRecord
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionRecord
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
    private val socialSignupPort = mock(SocialSignupTransactionPort::class.java)
    private val properties = mock(kr.co.mate.mate_api.global.config.properties.AuthenticationProperties::class.java)
    private val service =
        GoogleOAuthLoginTransactionService(
            authorizationPort,
            identityPort,
            accountPort,
            socialSignupPort,
            properties,
            Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
        )

    init {
        `when`(properties.oauthSessionCompletionValidity).thenReturn(Duration.ofMinutes(5))
        `when`(properties.socialSignupValidity).thenReturn(Duration.ofMinutes(15))
    }

    @Test
    fun `existing provider subject locks active account and stores authenticated member without issuing a session`() {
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
        `when`(identityPort.updateAfterAuthentication(SocialIdentityAuthenticationCommand(identity.id, NOW, null))).thenReturn(true)
        `when`(
            authorizationPort.markAuthenticated(OAuthAuthenticatedAccountCommand(TRANSACTION_ID, ACCOUNT_ID, NOW, NOW.plusMinutes(5))),
        ).thenReturn(true)

        val outcome =
            service.complete(TRANSACTION_ID, googleIdentity(verifiedEmail = null))

        assertThat(outcome).isEqualTo(GoogleOAuthLoginTransactionOutcome.ExistingAccount(ACCOUNT_ID, NOW.plusMinutes(5)))
        inOrder(authorizationPort, socialSignupPort, identityPort, accountPort).apply {
            verify(authorizationPort).findByIdForUpdate(TRANSACTION_ID)
            verify(socialSignupPort).findPendingByProviderAndSubjectForUpdate(SocialAuthProvider.GOOGLE, SUBJECT)
            verify(socialSignupPort).markReplaced(
                stalePending.id,
                kr.co.mate.mate_api.domain.auth.enums.SocialSignupFailureReason.REPLACED_BY_NEW_AUTHORIZATION,
                NOW,
            )
            verify(identityPort).findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)
            verify(accountPort).findByIdForUpdate(ACCOUNT_ID)
            verify(identityPort).updateAfterAuthentication(SocialIdentityAuthenticationCommand(identity.id, NOW, null))
            verify(
                authorizationPort,
            ).markAuthenticated(OAuthAuthenticatedAccountCommand(TRANSACTION_ID, ACCOUNT_ID, NOW, NOW.plusMinutes(5)))
        }
    }

    @Test
    fun `missing identity completes OAuth as new account without touching account or session`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(null)
        `when`(socialSignupPort.insertIfAbsent(anySignupInsert())).thenReturn(signupRecord())
        `when`(authorizationPort.markCompleted(TRANSACTION_ID, NOW)).thenReturn(true)

        val outcome = service.complete(TRANSACTION_ID, googleIdentity())

        assertThat(outcome).isEqualTo(GoogleOAuthLoginTransactionOutcome.NewAccount(NOW.plusMinutes(15)))
        val stored = capturedSignupInsert()
        assertThat(stored.id).isEqualTo(TRANSACTION_ID)
        assertThat(stored.tokenDigest).isEqualTo("browser-digest")
        assertThat(stored.returnOrigin).isEqualTo("https://mate.example")
        verifyNoInteractions(accountPort)
        verify(identityPort, never()).updateAfterAuthentication(anyIdentityAuthentication())
    }

    @Test
    fun `inactive linked account terminates OAuth without issuing session`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(identity())
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(AccountStatus.SUSPENDED))
        `when`(authorizationPort.markFailed(TRANSACTION_ID, NOW)).thenReturn(true)

        val outcome = service.complete(TRANSACTION_ID, googleIdentity())

        assertThat(outcome).isEqualTo(GoogleOAuthLoginTransactionOutcome.AccountNotActive)
        verify(identityPort, never()).updateAfterAuthentication(anyIdentityAuthentication())
    }

    @Test
    fun `new subject without verified email fails authorization without creating a ticket`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(null)
        `when`(authorizationPort.markFailed(TRANSACTION_ID, NOW)).thenReturn(true)

        val outcome = service.complete(TRANSACTION_ID, googleIdentity(null))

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

        val outcome = service.complete(TRANSACTION_ID, identity)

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

        service.complete(TRANSACTION_ID, identity)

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
            service.complete(TRANSACTION_ID, googleIdentity())
        }
        verifyNoInteractions(identityPort)
    }

    @Test
    fun `identity timestamp persistence failure aborts authorization completion`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization())
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)).thenReturn(identity())
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(
            identityPort.updateAfterAuthentication(
                SocialIdentityAuthenticationCommand(1L, NOW, Email.of("snapshot@example.com")),
            ),
        ).thenReturn(false)

        assertInternalError {
            service.complete(TRANSACTION_ID, googleIdentity())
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

    @Test
    fun `네이버 신규 사용자는 같은 이메일 계정을 찾지 않고 NAVER 가입 후보로 저장한다`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization(SocialAuthProvider.NAVER))
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.NAVER, SUBJECT)).thenReturn(null)
        `when`(socialSignupPort.insertIfAbsent(anySignupInsert())).thenReturn(signupRecord())
        `when`(authorizationPort.markCompleted(TRANSACTION_ID, NOW)).thenReturn(true)

        val outcome = service.complete(TRANSACTION_ID, googleIdentity(), SocialAuthProvider.NAVER)

        assertThat(outcome).isEqualTo(GoogleOAuthLoginTransactionOutcome.NewAccount(NOW.plusMinutes(15)))
        val stored = capturedSignupInsert()
        assertThat(stored.provider).isEqualTo(SocialAuthProvider.NAVER)
        assertThat(stored.verifiedEmail).isEqualTo(Email.of("snapshot@example.com"))
        verify(socialSignupPort).findPendingByProviderAndSubjectForUpdate(SocialAuthProvider.NAVER, SUBJECT)
        verify(identityPort, never()).findByProviderAndSubject(SocialAuthProvider.GOOGLE, SUBJECT)
    }

    @Test
    fun `네이버 이메일 제공에 동의하지 않으면 가입 후보 없이 거절한다`() {
        `when`(authorizationPort.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization(SocialAuthProvider.NAVER))
        `when`(identityPort.findByProviderAndSubject(SocialAuthProvider.NAVER, SUBJECT)).thenReturn(null)
        `when`(authorizationPort.markFailed(TRANSACTION_ID, NOW)).thenReturn(true)

        val outcome = service.complete(TRANSACTION_ID, googleIdentity(null), SocialAuthProvider.NAVER)

        assertThat(outcome).isEqualTo(GoogleOAuthLoginTransactionOutcome.VerifiedEmailRequired)
        verify(socialSignupPort, never()).insertIfAbsent(anySignupInsert())
    }

    private fun authorization(provider: SocialAuthProvider = SocialAuthProvider.GOOGLE) =
        OAuthAuthorizationRecord(
            id = TRANSACTION_ID,
            provider = provider,
            stateDigest = "state-digest",
            browserBindingDigest = "browser-digest",
            nonceDigest = "nonce-digest",
            encryptedPkceVerifier = null,
            returnTo = "/bids",
            returnOrigin = "https://mate.example",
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
            "https://local.mate-bid.com:3000",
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
            "https://local.mate-bid.com:3000",
            NOW,
            NOW.plusMinutes(15),
        )
    }

    private companion object {
        const val ACCOUNT_ID = 7L
        val TRANSACTION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val SIGNUP_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000151")
        val SUBJECT: SocialSubject = SocialSubject.of("google-subject")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}
