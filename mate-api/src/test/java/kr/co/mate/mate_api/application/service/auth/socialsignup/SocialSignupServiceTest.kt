package kr.co.mate.mate_api.application.service.auth.socialsignup

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.AgreementAcceptanceCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupAttemptCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermPort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermRecord
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionRecord
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class SocialSignupServiceTest {
    private val signupPort = mock(SocialSignupTransactionPort::class.java)
    private val agreementPort = mock(AgreementTermPort::class.java)
    private val secrets = mock(AuthenticationSecretPort::class.java)
    private val transactions =
        mock(SocialSignupTransactionService::class.java) { invocation ->
            if (invocation.method.name == "complete") {
                SIGNUP_RESULT
            } else {
                org.mockito.Mockito.RETURNS_DEFAULTS
                    .answer(invocation)
            }
        }
    private val oauthSecrets = mock(kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort::class.java)
    private val originPolicy =
        kr.co.mate.mate_api.application.service.auth.oauth.OAuthFrontendOriginPolicy(
            kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties(
                ORIGIN,
                true,
                true,
                allowedFrontendOrigins = listOf(ORIGIN),
            ),
        )
    private val policy = SocialSignupAttemptPolicy(oauthSecrets, originPolicy)
    private val service =
        SocialSignupService(signupPort, agreementPort, secrets, transactions, policy, FIXED_CLOCK)

    @Test
    fun `current returns only verified profile snapshot and DB current agreements`() {
        `when`(oauthSecrets.digestBrowserBinding("raw-ticket")).thenReturn("ticket-digest")
        `when`(oauthSecrets.matchesDigest("ticket-digest", "ticket-digest")).thenReturn(true)
        `when`(signupPort.findById(FLOW_ID)).thenReturn(ticket())
        `when`(agreementPort.findCurrentRequired()).thenReturn(terms())

        val result = service.getCurrent(attempt("raw-ticket"))

        assertThat(result.verifiedEmail).isEqualTo(Email.of("verified@example.com"))
        assertThat(result.suggestedName).isEqualTo("제안 이름")
        assertThat(result.requiredAgreements.map { it.code }).containsExactlyInAnyOrderElementsOf(AgreementCode.entries)
        assertThat(result.requiredAgreements.map { it.content }).containsOnly("가입 화면 테스트 문구")
        assertThat(result.toString()).doesNotContain("verified@example.com", "제안 이름", "가입 화면 테스트 문구")
    }

    @Test
    fun `expired ticket is terminal and cannot reach agreement catalog`() {
        `when`(oauthSecrets.digestBrowserBinding("expired-ticket")).thenReturn("ticket-digest")
        `when`(oauthSecrets.matchesDigest("ticket-digest", "ticket-digest")).thenReturn(true)
        `when`(signupPort.findById(FLOW_ID)).thenReturn(ticket(expiresAt = NOW))

        assertThatThrownBy { service.getCurrent(attempt("expired-ticket")) }
            .isInstanceOfSatisfying(SocialSignupTerminalException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_EXPIRED)
            }
    }

    @Test
    fun `complete normalizes existing phone contract and delegates redacted prepared input`() {
        `when`(oauthSecrets.digestBrowserBinding("raw-ticket")).thenReturn("ticket-digest")
        `when`(oauthSecrets.matchesDigest("ticket-digest", "ticket-digest")).thenReturn(true)
        `when`(signupPort.findById(FLOW_ID)).thenReturn(ticket())
        `when`(secrets.generateRefreshToken(anyUuid())).thenReturn(REFRESH)

        service.complete(
            CompleteSocialSignupCommand(
                attempt("raw-ticket"),
                "  가입자  ",
                null,
                "02-123-4567",
                terms().map { AgreementAcceptanceCommand(it.code, it.version) },
            ),
        )

        val prepared =
            org.mockito.Mockito
                .mockingDetails(transactions)
                .invocations
                .single { it.method.name == "complete" }
                .getArgument<PreparedSocialSignup>(0)
        assertThat(prepared.profile.name).isEqualTo("가입자")
        assertThat(prepared.profile.mobilePhone?.value).isEqualTo("021234567")
        assertThat(prepared.toString()).doesNotContain("가입자", "021234567", "ticket-digest", REFRESH.value)
    }

    private fun ticket(expiresAt: OffsetDateTime = NOW.plusMinutes(15)) =
        SocialSignupTransactionRecord(
            UUID.fromString("00000000-0000-0000-0000-000000000149"),
            SocialAuthProvider.GOOGLE,
            SocialSubject.of("google-subject"),
            "ticket-digest",
            Email.of("verified@example.com"),
            "제안 이름",
            "https://example.com/profile.png",
            "/bids",
            "https://local.mate-bid.com:3000",
            SocialSignupStatus.PENDING,
            null,
            NOW.minusMinutes(1),
            expiresAt,
            null,
            null,
        )

    private fun terms() = AgreementCode.entries.map { AgreementTermRecord(it, "v1", it.name, NOW.minusDays(1), "가입 화면 테스트 문구") }

    private fun anyUuid(): UUID {
        any<UUID>()
        return SESSION_ID
    }

    private fun attempt(raw: String) = SocialSignupAttemptCommand(FLOW_ID, raw, ORIGIN)

    private companion object {
        const val ORIGIN = "https://local.mate-bid.com:3000"
        val FLOW_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        val FIXED_CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC)
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000150")
        val REFRESH =
            kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken(
                SESSION_ID,
                "$SESSION_ID.${"R".repeat(43)}",
                "refresh-digest",
            )
        val SIGNUP_RESULT =
            SignupResult(
                1L,
                Email.of("verified@example.com"),
                SESSION_ID,
                AuthenticationAccessToken("access", NOW.plusMinutes(30)),
                BrowserRefreshToken(SESSION_ID, REFRESH.value),
                NOW.plusDays(7),
            )
    }
}
