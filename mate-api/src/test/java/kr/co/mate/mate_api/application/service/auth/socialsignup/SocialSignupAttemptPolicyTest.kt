package kr.co.mate.mate_api.application.service.auth.socialsignup

import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionRecord
import kr.co.mate.mate_api.application.service.auth.oauth.OAuthFrontendOriginPolicy
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class SocialSignupAttemptPolicyTest {
    private val secrets =
        mock(OAuthSecretPort::class.java).apply {
            `when`(matchesDigest("digest-a", "digest-a")).thenReturn(true)
        }
    private val properties = AuthenticationHttpProperties(ORIGIN, true, true, allowedFrontendOrigins = listOf(ORIGIN, OTHER_ORIGIN))
    private val policy = SocialSignupAttemptPolicy(secrets, OAuthFrontendOriginPolicy(properties))

    @Test
    fun `matching attempt binding and starting origin are accepted before deadline`() {
        assertThatCode { policy.requireUsable(record(), FLOW_ID, "digest-a", ORIGIN, NOW) }.doesNotThrowAnyException()
    }

    @Test
    fun `cookie value from another attempt is rejected even under selected cookie name`() {
        assertInvalid { policy.requireUsable(record(), FLOW_ID, "digest-b", ORIGIN, NOW) }
    }

    @Test
    fun `flowId cannot select another signup with matching credential`() {
        assertInvalid { policy.requireUsable(record(), UUID.randomUUID(), "digest-a", ORIGIN, NOW) }
    }

    @Test
    fun `another allowed frontend cannot read or complete this signup`() {
        assertThatThrownBy { policy.requireUsable(record(), FLOW_ID, "digest-a", OTHER_ORIGIN, NOW) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
            }
    }

    @Test
    fun `removed frontend is rejected even when it still matches the saved origin`() {
        val changed =
            SocialSignupAttemptPolicy(
                secrets,
                OAuthFrontendOriginPolicy(
                    AuthenticationHttpProperties(OTHER_ORIGIN, true, true, allowedFrontendOrigins = listOf(OTHER_ORIGIN)),
                ),
            )
        assertThatThrownBy { changed.requireUsable(record(), FLOW_ID, "digest-a", ORIGIN, NOW) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
            }
    }

    @Test
    fun `signup expires exactly at stored deadline`() {
        assertThatThrownBy { policy.requireUsable(record(), FLOW_ID, "digest-a", ORIGIN, NOW.plusMinutes(15)) }
            .isInstanceOfSatisfying(SocialSignupTerminalException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_EXPIRED)
            }
    }

    @Test
    fun `consumed and replaced signup or time before issuance are rejected`() {
        for (state in listOf(SocialSignupStatus.CONSUMED, SocialSignupStatus.REPLACED, SocialSignupStatus.FAILED)) {
            assertInvalid { policy.requireUsable(record(state), FLOW_ID, "digest-a", ORIGIN, NOW) }
        }
        assertInvalid { policy.requireUsable(record(), FLOW_ID, "digest-a", ORIGIN, NOW.minusNanos(1)) }
    }

    private fun assertInvalid(action: () -> Unit) {
        assertThatThrownBy { action() }.isInstanceOfSatisfying(SocialSignupTerminalException::class.java) {
            assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)
        }
    }

    private fun record(status: SocialSignupStatus = SocialSignupStatus.PENDING) =
        SocialSignupTransactionRecord(
            FLOW_ID,
            SocialAuthProvider.GOOGLE,
            SocialSubject.of("google-subject-a"),
            "digest-a",
            Email.of("a@example.com"),
            null,
            null,
            "/bids",
            ORIGIN,
            status,
            null,
            NOW,
            NOW.plusMinutes(15),
            null,
            null,
        )

    private companion object {
        const val ORIGIN = "https://local.mate.example:3000"
        const val OTHER_ORIGIN = "https://dev.mate.example"
        val FLOW_ID: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-09-28T00:00:00Z")
    }
}
