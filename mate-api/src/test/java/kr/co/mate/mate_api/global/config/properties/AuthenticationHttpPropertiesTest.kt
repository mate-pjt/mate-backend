package kr.co.mate.mate_api.global.config.properties

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class AuthenticationHttpPropertiesTest {
    @Test
    fun `local and development origins are accepted together`() {
        val origins = listOf("https://local.mate.example:3000", "https://dev.mate.example")
        val properties = AuthenticationHttpProperties(origins.last(), true, true, allowedFrontendOrigins = origins)

        assertThat(properties.allowedFrontendOrigins).containsExactlyElementsOf(origins)
    }

    @Test
    fun `empty allowed origins are rejected`() {
        assertThatThrownBy {
            AuthenticationHttpProperties("https://mate.example", true, true, allowedFrontendOrigins = emptyList())
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `duplicate allowed origins are rejected`() {
        assertThatThrownBy {
            AuthenticationHttpProperties(
                "https://mate.example",
                true,
                true,
                allowedFrontendOrigins = listOf("https://mate.example", "https://mate.example"),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `default origin must belong to allowed origins`() {
        assertThatThrownBy {
            AuthenticationHttpProperties(
                "https://mate.example",
                true,
                true,
                allowedFrontendOrigins = listOf("https://other.example"),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `invalid additional origin is rejected even when default origin is valid`() {
        listOf(
            "",
            " ",
            "https://dev.example/",
            "https://dev.example:0",
            "https://dev.example:65536",
            "https://dev.example:",
            "https://user@dev.example",
            "https://dev.example\n",
        ).forEach { invalid ->
            assertThatThrownBy {
                AuthenticationHttpProperties(
                    "https://mate.example",
                    true,
                    true,
                    allowedFrontendOrigins = listOf("https://mate.example", invalid),
                )
            }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun `exact HTTP origins are accepted`() {
        AuthenticationHttpProperties(
            frontendOrigin = "http://localhost:3000",
            refreshCookieSecure = false,
            refreshOriginRequired = false,
            allowedFrontendOrigins = listOf("http://localhost:3000"),
        )
        AuthenticationHttpProperties(
            frontendOrigin = "https://mate.example",
            refreshCookieSecure = true,
            refreshOriginRequired = true,
            allowedFrontendOrigins = listOf("https://mate.example"),
        )
    }

    @Test
    fun `wildcard path query fragment and non-http origins are rejected`() {
        listOf(
            "*",
            "https://*.mate.example",
            "https://mate.example/path",
            "https://mate.example?query=value",
            "https://mate.example#fragment",
            "file://mate.example",
        ).forEach { origin ->
            assertThatThrownBy {
                AuthenticationHttpProperties(
                    frontendOrigin = origin,
                    refreshCookieSecure = true,
                    refreshOriginRequired = true,
                    allowedFrontendOrigins = listOf(origin),
                )
            }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }
}
