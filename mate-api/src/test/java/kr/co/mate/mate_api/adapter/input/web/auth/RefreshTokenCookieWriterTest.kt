package kr.co.mate.mate_api.adapter.input.web.auth

import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class RefreshTokenCookieWriterTest {
    private val now = Instant.parse("2026-08-10T00:00:03Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val token =
        BrowserRefreshToken(
            UUID.fromString("00000000-0000-0000-0000-000000000001"),
            "00000000-0000-0000-0000-000000000001.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        )

    @Test
    fun `cookie uses remaining absolute lifetime and final host-only security attributes`() {
        val writer =
            RefreshTokenCookieWriter(
                AuthenticationHttpProperties(
                    frontendOrigin = "https://mate.example",
                    refreshCookieSecure = true,
                    refreshOriginRequired = true,
                    allowedFrontendOrigins = listOf("https://mate.example"),
                ),
                clock,
            )

        val cookie = writer.write(token, OffsetDateTime.ofInstant(now.plusSeconds(604_797), ZoneOffset.UTC))

        assertThat(cookie).isNotNull
        assertThat(cookie!!.name).isEqualTo("mate_refresh_token")
        assertThat(cookie.value).isEqualTo(token.value)
        assertThat(cookie.isHttpOnly).isTrue()
        assertThat(cookie.isSecure).isTrue()
        assertThat(cookie.sameSite).isEqualTo("Lax")
        assertThat(cookie.path).isEqualTo("/api/v1/auth")
        assertThat(cookie.domain).isNull()
        assertThat(cookie.maxAge.seconds).isEqualTo(604_797)
        assertThat(cookie.toString()).doesNotContain("Domain=")
    }

    @Test
    fun `expired or zero lifetime does not write a refresh cookie`() {
        val writer =
            RefreshTokenCookieWriter(
                AuthenticationHttpProperties(
                    frontendOrigin = "http://localhost:3000",
                    refreshCookieSecure = false,
                    refreshOriginRequired = false,
                    allowedFrontendOrigins = listOf("http://localhost:3000"),
                ),
                clock,
            )

        assertThat(writer.write(token, OffsetDateTime.ofInstant(now, ZoneOffset.UTC))).isNull()
        assertThat(writer.write(token, OffsetDateTime.ofInstant(now.minusSeconds(1), ZoneOffset.UTC))).isNull()
    }

    @Test
    fun `clear cookie expires the same host-only path without exposing credential`() {
        val writer =
            RefreshTokenCookieWriter(
                AuthenticationHttpProperties(
                    frontendOrigin = "https://mate.example",
                    refreshCookieSecure = true,
                    refreshOriginRequired = true,
                    allowedFrontendOrigins = listOf("https://mate.example"),
                ),
                clock,
            )

        val cookie = writer.clear()

        assertThat(cookie.name).isEqualTo("mate_refresh_token")
        assertThat(cookie.value).isEmpty()
        assertThat(cookie.maxAge.seconds).isZero()
        assertThat(cookie.isHttpOnly).isTrue()
        assertThat(cookie.isSecure).isTrue()
        assertThat(cookie.sameSite).isEqualTo("Lax")
        assertThat(cookie.path).isEqualTo("/api/v1/auth")
        assertThat(cookie.domain).isNull()
    }
}
