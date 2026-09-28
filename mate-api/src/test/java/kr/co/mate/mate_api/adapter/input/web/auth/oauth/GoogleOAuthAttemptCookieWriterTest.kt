package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class GoogleOAuthAttemptCookieWriterTest {
    private val writer =
        OAuthAttemptCookieWriter(
            AuthenticationHttpProperties(
                frontendOrigin = "https://mate.example",
                refreshCookieSecure = true,
                refreshOriginRequired = true,
                allowedFrontendOrigins = listOf("https://mate.example"),
            ),
            Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
        )

    @Test
    fun `attempt cookie is host only HttpOnly secure SameSite Lax and expires with authorization`() {
        val cookie = requireNotNull(writer.write(FLOW_ID, "browser-binding", NOW.plusMinutes(5)))

        assertThat(cookie.name).isEqualTo("${OAuthAttemptCookieWriter.COOKIE_NAME_PREFIX}$FLOW_ID")
        assertThat(cookie.value).isEqualTo("browser-binding")
        assertThat(cookie.domain).isNull()
        assertThat(cookie.path).isEqualTo("/api/v1/auth")
        assertThat(cookie.isHttpOnly).isTrue()
        assertThat(cookie.isSecure).isTrue()
        assertThat(cookie.sameSite).isEqualTo("Lax")
        assertThat(cookie.maxAge).isEqualTo(Duration.ofMinutes(5))
    }

    @Test
    fun `expired attempt is not serialized and clear targets the shared authentication path`() {
        assertThat(writer.write(FLOW_ID, "expired-binding", NOW)).isNull()

        val cleared = writer.clear(FLOW_ID)
        assertThat(cleared.name).isEqualTo("${OAuthAttemptCookieWriter.COOKIE_NAME_PREFIX}$FLOW_ID")
        assertThat(cleared.value).isEmpty()
        assertThat(cleared.path).isEqualTo("/api/v1/auth")
        assertThat(cleared.maxAge).isEqualTo(Duration.ZERO)
        assertThat(cleared.domain).isNull()
    }

    private companion object {
        val FLOW_ID: java.util.UUID = java.util.UUID.fromString("00000000-0000-0000-0000-000000000234")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}
