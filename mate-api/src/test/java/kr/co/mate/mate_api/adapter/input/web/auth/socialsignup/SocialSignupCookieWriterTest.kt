package kr.co.mate.mate_api.adapter.input.web.auth.socialsignup

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class SocialSignupCookieWriterTest {
    private val writer =
        SocialSignupCookieWriter(
            AuthenticationHttpProperties("https://mate.example", true, true),
            Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
        )

    @Test
    fun `pending signup ticket is host only and scoped to the signup API until absolute expiry`() {
        val cookie = requireNotNull(writer.write("signup-ticket", NOW.plusMinutes(15)))

        assertThat(cookie.name).isEqualTo(SocialSignupCookieWriter.COOKIE_NAME)
        assertThat(cookie.value).isEqualTo("signup-ticket")
        assertThat(cookie.domain).isNull()
        assertThat(cookie.path).isEqualTo(SocialSignupCookieWriter.COOKIE_PATH)
        assertThat(cookie.isHttpOnly).isTrue()
        assertThat(cookie.isSecure).isTrue()
        assertThat(cookie.sameSite).isEqualTo("Lax")
        assertThat(cookie.maxAge).isEqualTo(Duration.ofMinutes(15))
    }

    @Test
    fun `expired signup ticket is not written and terminal clear expires the same cookie path`() {
        assertThat(writer.write("expired-ticket", NOW)).isNull()

        val cleared = writer.clear()
        assertThat(cleared.value).isEmpty()
        assertThat(cleared.path).isEqualTo(SocialSignupCookieWriter.COOKIE_PATH)
        assertThat(cleared.maxAge).isEqualTo(Duration.ZERO)
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}
