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
            AuthenticationHttpProperties("https://mate.example", true, true),
            Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
        )

    @Test
    fun `attempt cookie is host only HttpOnly secure SameSite Lax and expires with authorization`() {
        val cookie = requireNotNull(writer.write("browser-binding", NOW.plusMinutes(5)))

        assertThat(cookie.name).isEqualTo(OAuthAttemptCookieWriter.COOKIE_NAME)
        assertThat(cookie.value).isEqualTo("browser-binding")
        assertThat(cookie.domain).isNull()
        assertThat(cookie.path).isEqualTo(OAuthAttemptCookieWriter.COOKIE_PATH)
        assertThat(cookie.isHttpOnly).isTrue()
        assertThat(cookie.isSecure).isTrue()
        assertThat(cookie.sameSite).isEqualTo("Lax")
        assertThat(cookie.maxAge).isEqualTo(Duration.ofMinutes(5))
    }

    @Test
    fun `expired attempt is not serialized and clear targets the exact callback path`() {
        assertThat(writer.write("expired-binding", NOW)).isNull()

        val cleared = writer.clear()
        assertThat(cleared.name).isEqualTo(OAuthAttemptCookieWriter.COOKIE_NAME)
        assertThat(cleared.value).isEmpty()
        assertThat(cleared.path).isEqualTo(OAuthAttemptCookieWriter.COOKIE_PATH)
        assertThat(cleared.maxAge).isEqualTo(Duration.ZERO)
        assertThat(cleared.domain).isNull()
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}
