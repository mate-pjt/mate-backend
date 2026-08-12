package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties
import org.springframework.boot.web.server.autoconfigure.ServerProperties
import org.springframework.boot.web.server.autoconfigure.ServerProperties.ForwardHeadersStrategy
import org.springframework.context.annotation.Configuration

class ForwardedHeaderProfileConfigurationTest {
    private val contextRunner =
        ApplicationContextRunner()
            .withInitializer(ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration::class.java))
            .withUserConfiguration(
                ForwardedHeaderTestConfiguration::class.java,
            )

    @Test
    fun `local profile ignores forwarded headers`() {
        contextRunner
            .withPropertyValues("spring.profiles.active=local")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.getBean(ServerProperties::class.java).forwardHeadersStrategy)
                    .isEqualTo(ForwardHeadersStrategy.NONE)
                assertThat(context.getBean(AuthenticationHttpProperties::class.java).forwardedHeadersEnabled).isFalse()
            }
    }

    @Test
    fun `prod profile enables native forwarded headers only for configured load balancer CIDRs`() {
        prodContextRunner()
            .withPropertyValues("MATE_TRUSTED_PROXY_CIDRS=10.10.0.0/24,10.20.0.0/24")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.getBean(ServerProperties::class.java).forwardHeadersStrategy)
                    .isEqualTo(ForwardHeadersStrategy.NATIVE)

                val remoteIp = context.getBean(TomcatServerProperties::class.java).remoteip
                assertThat(remoteIp.remoteIpHeader).isEqualTo("X-Forwarded-For")
                assertThat(remoteIp.protocolHeader).isEqualTo("X-Forwarded-Proto")
                assertThat(remoteIp.internalProxies).isEqualTo("10.10.0.0/24,10.20.0.0/24")

                val authenticationHttp = context.getBean(AuthenticationHttpProperties::class.java)
                assertThat(authenticationHttp.forwardedHeadersEnabled).isTrue()
                assertThat(authenticationHttp.trustedProxyCidrs).isEqualTo("10.10.0.0/24,10.20.0.0/24")
            }
    }

    @Test
    fun `prod profile fails when trusted load balancer CIDRs are missing`() {
        prodContextRunner().run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure)
                .hasRootCauseMessage("Forwarded header를 활성화한 환경에는 신뢰할 load balancer CIDR이 필요합니다.")
        }
    }

    private fun prodContextRunner(): ApplicationContextRunner =
        contextRunner.withPropertyValues(
            "spring.profiles.active=prod",
            "MATE_AUTH_VERIFICATION_HMAC_KEY=bG9jYWwtdmVyaWZpY2F0aW9uLWhtYWMta2V5LTMyLWJ5dGVzISE=",
            "MATE_AUTH_RATE_LIMIT_HMAC_KEY=bG9jYWwtcmF0ZS1saW1pdC1obWFjLWtleS0zMi1ieXRlcyEhISE=",
            "MATE_FRONTEND_ORIGIN=https://mate.example",
            "MATE_AUTH_JWT_CURRENT_KEY_ID=prod-access-v1",
            "MATE_AUTH_JWT_CURRENT_BASE64_KEY=QEFCQ0RFRkdISUpLTE1OT1BRUlNUVVZXWFlaW1xdXl8=",
        )

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(
        AuthenticationHttpProperties::class,
        ServerProperties::class,
        TomcatServerProperties::class,
    )
    private class ForwardedHeaderTestConfiguration
}
