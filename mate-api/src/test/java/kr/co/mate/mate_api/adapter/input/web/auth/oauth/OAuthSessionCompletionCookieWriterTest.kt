package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class OAuthSessionCompletionCookieWriterTest {
    private val now = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    private val writer =
        OAuthSessionCompletionCookieWriter(
            AuthenticationHttpProperties("https://mate.example", true, true),
            AuthenticationProperties(),
            Clock.fixed(Instant.parse("2026-08-24T03:00:00Z"), ZoneOffset.UTC),
        )

    @Test
    fun `writes short host-only HttpOnly Lax cookie scoped to completion endpoint`() {
        val cookie = writer.write(BrowserRefreshToken(SESSION_ID, TOKEN), now.plusDays(7))

        assertThat(cookie?.name).isEqualTo("mate_oauth_session_completion")
        assertThat(cookie?.value).isEqualTo(TOKEN)
        assertThat(cookie?.path).isEqualTo("/api/v1/auth/oauth/google/session-completions")
        assertThat(cookie?.isHttpOnly).isTrue()
        assertThat(cookie?.isSecure).isTrue()
        assertThat(cookie?.sameSite).isEqualTo("Lax")
        assertThat(cookie?.maxAge).isEqualTo(AuthenticationProperties().oauthSessionCompletionValidity)
        assertThat(cookie?.domain).isNull()
    }

    @Test
    fun `clear preserves exact completion path and never names refresh cookie`() {
        val cookie = writer.clear()

        assertThat(cookie.name).isEqualTo("mate_oauth_session_completion")
        assertThat(cookie.path).isEqualTo("/api/v1/auth/oauth/google/session-completions")
        assertThat(cookie.maxAge.seconds).isZero()
    }

    private companion object {
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        const val TOKEN =
            "00000000-0000-0000-0000-000000000149.RRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRRR"
    }
}
