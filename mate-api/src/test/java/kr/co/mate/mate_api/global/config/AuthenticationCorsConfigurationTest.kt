package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest

class AuthenticationCorsConfigurationTest {
    @Test
    fun `credentialed CORS accepts both configured origins and rejects unlisted origin`() {
        val local = "https://local.mate.example:3000"
        val dev = "https://dev.mate.example"
        val properties =
            AuthenticationHttpProperties(
                frontendOrigin = dev,
                refreshCookieSecure = true,
                refreshOriginRequired = true,
                allowedFrontendOrigins = listOf(local, dev),
            )
        val source = AuthenticationCorsConfiguration().corsConfigurationSource(properties)
        val configuration = requireNotNull(source.getCorsConfiguration(MockHttpServletRequest("POST", "/api/v1/auth/token/refresh")))

        assertThat(configuration.checkOrigin(local)).isEqualTo(local)
        assertThat(configuration.checkOrigin(dev)).isEqualTo(dev)
        assertThat(configuration.checkOrigin("https://evil.example")).isNull()
        assertThat(configuration.allowCredentials).isTrue()
    }
}
