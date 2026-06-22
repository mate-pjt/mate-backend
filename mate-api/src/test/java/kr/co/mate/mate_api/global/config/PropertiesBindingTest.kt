package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.config.properties.NaraMarketProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.ApplicationContextRunner

class PropertiesBindingTest {
    private val contextRunner =
        ApplicationContextRunner()
            .withInitializer(ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration::class.java))
            .withUserConfiguration(AppConfig::class.java)

    @Test
    @DisplayName("JWT 설정이 application-api.yml에서 정상적으로 바인딩된다")
    fun jwtPropertiesBinding() {
        contextRunner.run { context ->
            val jwtProperties = context.getBean(JwtProperties::class.java)

            assertThat(jwtProperties.secret).isNotBlank()
            assertThat(jwtProperties.accessTokenExpiry).isEqualTo(1800000)
            assertThat(jwtProperties.refreshTokenExpiry).isEqualTo(604800000)
            assertThat(jwtProperties.refreshTokenExpiry).isGreaterThan(jwtProperties.accessTokenExpiry)
        }
    }

    @Test
    @DisplayName("나라장터 API 설정이 application-api.yml에서 정상적으로 바인딩된다")
    fun naraMarketPropertiesBinding() {
        contextRunner.run { context ->
            val naraMarketProperties = context.getBean(NaraMarketProperties::class.java)

            assertThat(naraMarketProperties.baseUrl).isEqualTo("https://apis.data.go.kr/1230000")
            assertThat(naraMarketProperties.serviceKey).isNotBlank()
            assertThat(naraMarketProperties.pageSize).isEqualTo(100)
        }
    }

    @Test
    @DisplayName("내부 API 설정이 application-api.yml에서 정상적으로 바인딩된다")
    fun internalApiPropertiesBinding() {
        contextRunner.run { context ->
            val internalApiProperties = context.getBean(InternalApiProperties::class.java)

            assertThat(internalApiProperties.ingestionToken).isEmpty()
            assertThat(internalApiProperties.tokenRequired).isFalse()
        }
    }

    @Test
    @DisplayName("내부 API 설정 override 값이 정상적으로 바인딩된다")
    fun internalApiPropertiesOverrideBinding() {
        contextRunner
            .withPropertyValues(
                "mate.internal-api.ingestion-token=override-token",
                "mate.internal-api.token-required=true",
            ).run { context ->
                val internalApiProperties = context.getBean(InternalApiProperties::class.java)

                assertThat(internalApiProperties.ingestionToken).isEqualTo("override-token")
                assertThat(internalApiProperties.tokenRequired).isTrue()
            }
    }
}
