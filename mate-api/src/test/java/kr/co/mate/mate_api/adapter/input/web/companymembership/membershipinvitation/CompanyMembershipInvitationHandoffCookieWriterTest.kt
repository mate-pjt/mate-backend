package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyMembershipInvitationHandoffCookieWriterTest {
    private val writer =
        CompanyMembershipInvitationHandoffCookieWriter(
            AuthenticationHttpProperties(
                frontendOrigin = "https://app.mate.example",
                allowedFrontendOrigins = listOf("https://app.mate.example"),
                refreshCookieSecure = true,
                refreshOriginRequired = true,
            ),
            Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC),
        )

    @Test
    fun `handoff cookie is browser-script-proof and scoped only to invitation APIs`() {
        val cookie = requireNotNull(writer.write("raw-handoff", OffsetDateTime.parse("2026-08-26T00:15:00Z")))

        assertThat(cookie.isHttpOnly).isTrue()
        assertThat(cookie.isSecure).isTrue()
        assertThat(cookie.sameSite).isEqualTo("Lax")
        assertThat(cookie.path).isEqualTo(CompanyMembershipInvitationHandoffCookieWriter.COOKIE_PATH)
        assertThat(cookie.maxAge).isEqualTo(Duration.ofMinutes(15))
        assertThat(writer.clear().maxAge).isEqualTo(Duration.ZERO)
    }
}
