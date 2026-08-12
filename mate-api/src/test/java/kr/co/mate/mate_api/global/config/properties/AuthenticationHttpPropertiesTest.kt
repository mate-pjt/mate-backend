package kr.co.mate.mate_api.global.config.properties

import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class AuthenticationHttpPropertiesTest {
    @Test
    fun `exact HTTP origins are accepted`() {
        AuthenticationHttpProperties("http://localhost:3000", false, false)
        AuthenticationHttpProperties("https://mate.example", true, true)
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
            assertThatThrownBy { AuthenticationHttpProperties(origin, true, true) }
                .isInstanceOf(IllegalArgumentException::class.java)
        }
    }
}
