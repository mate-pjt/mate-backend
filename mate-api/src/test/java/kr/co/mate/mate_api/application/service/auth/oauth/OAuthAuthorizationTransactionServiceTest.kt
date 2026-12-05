package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationPurpose
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class OAuthAuthorizationTransactionServiceTest {
    private val port = mock(OAuthAuthorizationTransactionPort::class.java)
    private val secrets = mock(OAuthSecretPort::class.java)
    private val service =
        OAuthAuthorizationTransactionService(
            port,
            secrets,
            Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
        )

    init {
        `when`(secrets.digestBrowserBinding("browser-secret")).thenReturn(BROWSER_DIGEST)
        `when`(secrets.digestBrowserBinding("other-browser")).thenReturn("other-browser-digest")
    }

    @Test
    fun `matching pending request is claimed exactly once and returns encrypted verifier`() {
        val record = authorization()
        `when`(port.findByStateDigestForUpdate(STATE_DIGEST)).thenReturn(record)
        `when`(secrets.matchesDigest(BROWSER_DIGEST, record.browserBindingDigest)).thenReturn(true)
        `when`(port.markClaimed(TRANSACTION_ID, NOW)).thenReturn(true)

        val claimed = service.claim(STATE_DIGEST, mapOf(TRANSACTION_ID to "browser-secret"))

        assertThat(claimed.transactionId).isEqualTo(TRANSACTION_ID)
        assertThat(claimed.expectedNonceDigest).isEqualTo(NONCE_DIGEST)
        assertThat(claimed.encryptedPkceVerifier).isEqualTo(ENCRYPTED_VERIFIER)
        assertThat(claimed.returnTo).isEqualTo("/bids")
    }

    @Test
    fun `different browser binding cannot claim authorization request`() {
        val record = authorization()
        `when`(port.findByStateDigestForUpdate(STATE_DIGEST)).thenReturn(record)
        `when`(secrets.matchesDigest("other-browser-digest", record.browserBindingDigest)).thenReturn(false)

        assertAuthenticationError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) {
            service.claim(STATE_DIGEST, mapOf(TRANSACTION_ID to "other-browser"))
        }

        verify(port, never()).markClaimed(TRANSACTION_ID, NOW)
    }

    @Test
    fun `user login callback cannot claim an admin login attempt and admin callback cannot claim a user attempt`() {
        `when`(port.findByStateDigestForUpdate(STATE_DIGEST)).thenReturn(authorization(purpose = OAuthAuthorizationPurpose.ADMIN_LOGIN))
        assertAuthenticationError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) {
            service.claim(STATE_DIGEST, mapOf(TRANSACTION_ID to "browser-secret"), OAuthAuthorizationPurpose.USER_LOGIN)
        }

        `when`(port.findByStateDigestForUpdate(STATE_DIGEST)).thenReturn(authorization())
        assertAuthenticationError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) {
            service.claim(STATE_DIGEST, mapOf(TRANSACTION_ID to "browser-secret"), OAuthAuthorizationPurpose.ADMIN_LOGIN)
        }

        verify(port, never()).markClaimed(TRANSACTION_ID, NOW)
    }

    @Test
    fun `expired authorization request cannot be claimed`() {
        `when`(port.findByStateDigestForUpdate(STATE_DIGEST)).thenReturn(authorization(expiresAt = NOW))

        assertAuthenticationError(AuthenticationErrorCode.OAUTH_REQUEST_EXPIRED) {
            service.claim(STATE_DIGEST, mapOf(TRANSACTION_ID to "browser-secret"))
        }

        verify(port, never()).markClaimed(TRANSACTION_ID, NOW)
    }

    @Test
    fun `already claimed authorization request cannot be reused`() {
        `when`(port.findByStateDigestForUpdate(STATE_DIGEST))
            .thenReturn(authorization(status = OAuthAuthorizationStatus.CLAIMED, encryptedVerifier = null))

        assertAuthenticationError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) {
            service.claim(STATE_DIGEST, mapOf(TRANSACTION_ID to "browser-secret"))
        }

        verify(port, never()).markClaimed(TRANSACTION_ID, NOW)
    }

    @Test
    fun `create delegates the complete pending authorization record without reinterpretation`() {
        val command =
            OAuthAuthorizationInsertCommand(
                TRANSACTION_ID,
                SocialAuthProvider.GOOGLE,
                STATE_DIGEST,
                STORED_BROWSER_DIGEST,
                NONCE_DIGEST,
                ENCRYPTED_VERIFIER,
                "/bids",
                "https://mate.example",
                NOW,
                NOW.plusMinutes(5),
            )
        val expected = authorization()
        `when`(port.insert(command)).thenReturn(expected)

        assertThat(service.create(command)).isSameAs(expected)
    }

    @Test
    fun `missing verifier and lost claim race are rejected without returning partial secrets`() {
        val missingVerifier = authorization(encryptedVerifier = null)
        `when`(port.findByStateDigestForUpdate(STATE_DIGEST)).thenReturn(missingVerifier)
        `when`(secrets.matchesDigest(BROWSER_DIGEST, missingVerifier.browserBindingDigest)).thenReturn(true)

        assertAuthenticationError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) {
            service.claim(STATE_DIGEST, mapOf(TRANSACTION_ID to "browser-secret"))
        }

        val claimRace = authorization()
        `when`(port.findByStateDigestForUpdate(STATE_DIGEST)).thenReturn(claimRace)
        `when`(secrets.matchesDigest(BROWSER_DIGEST, claimRace.browserBindingDigest)).thenReturn(true)
        `when`(port.markClaimed(TRANSACTION_ID, NOW)).thenReturn(false)
        assertAuthenticationError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) {
            service.claim(STATE_DIGEST, mapOf(TRANSACTION_ID to "browser-secret"))
        }
    }

    @Test
    fun `fail is idempotent for missing and terminal requests but persists claimed failure`() {
        `when`(port.findByIdForUpdate(TRANSACTION_ID))
            .thenReturn(
                null,
                authorization(status = OAuthAuthorizationStatus.COMPLETED),
                authorization(status = OAuthAuthorizationStatus.CLAIMED),
            )
        `when`(port.markFailed(TRANSACTION_ID, NOW)).thenReturn(true)

        repeat(3) { service.fail(TRANSACTION_ID) }

        verify(port).markFailed(TRANSACTION_ID, NOW)
    }

    @Test
    fun `failed terminal transition is surfaced as internal consistency failure`() {
        `when`(port.findByIdForUpdate(TRANSACTION_ID)).thenReturn(authorization(status = OAuthAuthorizationStatus.CLAIMED))
        `when`(port.markFailed(TRANSACTION_ID, NOW)).thenReturn(false)

        assertThatThrownBy { service.fail(TRANSACTION_ID) }
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    private fun authorization(
        status: OAuthAuthorizationStatus = OAuthAuthorizationStatus.PENDING,
        encryptedVerifier: String? = ENCRYPTED_VERIFIER,
        expiresAt: OffsetDateTime = NOW.plusMinutes(5),
        purpose: OAuthAuthorizationPurpose = OAuthAuthorizationPurpose.USER_LOGIN,
    ) = OAuthAuthorizationRecord(
        id = TRANSACTION_ID,
        provider = SocialAuthProvider.GOOGLE,
        stateDigest = STATE_DIGEST,
        browserBindingDigest = STORED_BROWSER_DIGEST,
        nonceDigest = NONCE_DIGEST,
        encryptedPkceVerifier = encryptedVerifier,
        returnTo = "/bids",
        returnOrigin = "https://mate.example",
        status = status,
        issuedAt = NOW.minusMinutes(1),
        expiresAt = expiresAt,
        claimedAt = null,
        completedAt = null,
        failedAt = null,
        purpose = purpose,
    )

    private fun assertAuthenticationError(
        expected: AuthenticationErrorCode,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(expected)
            }
    }

    private companion object {
        val TRANSACTION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        const val STATE_DIGEST = "state-digest"
        const val BROWSER_DIGEST = "browser-digest"
        const val STORED_BROWSER_DIGEST = "stored-browser-digest"
        const val NONCE_DIGEST = "nonce-digest"
        const val ENCRYPTED_VERIFIER = "encrypted-verifier"
    }
}
