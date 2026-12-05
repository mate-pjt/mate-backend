package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import java.net.URI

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

    @Test
    fun `관리자 API는 관리자 화면 주소만 쿠키 포함 CORS로 허용하고 사용자 프론트 주소는 거절한다`() {
        val frontend = "https://dev.mate.example"
        val admin = "https://admin.mate.example"
        val properties =
            AuthenticationHttpProperties(
                frontendOrigin = frontend,
                refreshCookieSecure = true,
                refreshOriginRequired = true,
                allowedFrontendOrigins = listOf(frontend),
            )
        val adminProperties = AdminAuthProperties(googleRedirectUri = URI("$admin/api/auth/callback"))
        val source = AuthenticationCorsConfiguration().corsConfigurationSource(properties, adminProperties)
        val adminApi = requireNotNull(source.getCorsConfiguration(MockHttpServletRequest("GET", "/api/v1/admin/me")))
        val userApi = requireNotNull(source.getCorsConfiguration(MockHttpServletRequest("GET", "/api/v1/auth/me")))

        assertThat(adminApi.checkOrigin(admin)).isEqualTo(admin)
        assertThat(adminApi.checkOrigin(frontend)).isNull()
        assertThat(userApi.checkOrigin(frontend)).isEqualTo(frontend)
        assertThat(userApi.checkOrigin(admin)).isNull()

        val noAdminOrigin = AuthenticationCorsConfiguration().corsConfigurationSource(properties, AdminAuthProperties())
        val closedAdminApi = requireNotNull(noAdminOrigin.getCorsConfiguration(MockHttpServletRequest("GET", "/api/v1/admin/me")))
        assertThat(closedAdminApi.checkOrigin(admin)).isNull()
        assertThat(closedAdminApi.checkOrigin(frontend)).isNull()
    }
}
