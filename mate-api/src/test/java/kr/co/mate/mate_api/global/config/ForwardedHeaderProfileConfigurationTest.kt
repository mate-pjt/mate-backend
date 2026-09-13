package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.config.runtime.SsmConfigDataTestSupport
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties
import org.springframework.boot.web.server.autoconfigure.ServerProperties
import org.springframework.boot.web.server.autoconfigure.ServerProperties.ForwardHeadersStrategy
import org.springframework.context.annotation.Configuration

class ForwardedHeaderProfileConfigurationTest {
    @Test
    fun `local profile ignores forwarded headers`() {
        SsmConfigDataTestSupport("local").use { fixture ->
            fixture.run(ForwardedHeaderTestConfiguration::class.java).use { context ->
                assertThat(context.getBean(ServerProperties::class.java).forwardHeadersStrategy).isEqualTo(ForwardHeadersStrategy.NONE)
                assertThat(context.getBean(AuthenticationHttpProperties::class.java).forwardedHeadersEnabled).isFalse()
            }
            assertThat(fixture.requests).isEmpty()
        }
    }

    @Test
    fun `prod profile enables native forwarded headers only for configured load balancer CIDRs`() {
        SsmConfigDataTestSupport("prod").use { fixture ->
            fixture
                .run(
                    ForwardedHeaderTestConfiguration::class.java,
                    listOf("MATE_TRUSTED_PROXY_CIDRS=10.10.0.0/24,10.20.0.0/24"),
                ).use { context ->
                    assertThat(
                        context.getBean(ServerProperties::class.java).forwardHeadersStrategy,
                    ).isEqualTo(ForwardHeadersStrategy.NATIVE)
                    val remoteIp = context.getBean(TomcatServerProperties::class.java).remoteip
                    assertThat(remoteIp.remoteIpHeader).isEqualTo("X-Forwarded-For")
                    assertThat(remoteIp.protocolHeader).isEqualTo("X-Forwarded-Proto")
                    assertThat(remoteIp.internalProxies).isEqualTo("10.10.0.0/24,10.20.0.0/24")
                    val authenticationHttp = context.getBean(AuthenticationHttpProperties::class.java)
                    assertThat(authenticationHttp.forwardedHeadersEnabled).isTrue()
                    assertThat(authenticationHttp.trustedProxyCidrs).isEqualTo("10.10.0.0/24,10.20.0.0/24")
                }
        }
    }

    @Test
    fun `prod profile fails when trusted load balancer CIDRs are missing`() {
        SsmConfigDataTestSupport("prod").use { fixture ->
            assertThatThrownBy { fixture.run(ForwardedHeaderTestConfiguration::class.java).close() }
                .hasRootCauseMessage("Forwarded header를 활성화한 환경에는 신뢰할 load balancer CIDR이 필요합니다.")
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AuthenticationHttpProperties::class, ServerProperties::class, TomcatServerProperties::class)
    private class ForwardedHeaderTestConfiguration
}
