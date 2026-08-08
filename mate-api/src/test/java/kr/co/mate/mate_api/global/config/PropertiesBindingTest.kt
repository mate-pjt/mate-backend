package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.config.properties.NaraMarketProperties
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.time.Duration

class PropertiesBindingTest {
    private val contextRunner =
        ApplicationContextRunner()
            .withInitializer(ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration::class.java))
            .withUserConfiguration(AppConfig::class.java)

    @Test
    @DisplayName("구매품목 수동 Airflow 기본 DAG ID는 pipeline dag_id와 일치한다")
    fun airflowPurchaseItemManualDagIdBinding() {
        contextRunner.run { context ->
            val airflowProperties = context.getBean(AirflowProperties::class.java)

            assertThat(airflowProperties.purchaseItemManualDagId).isEqualTo("nara_bid_notice_purchase_item_manual")
        }
    }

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

    @Test
    @DisplayName("source payload 처리 설정이 application-api.yml에서 정상적으로 바인딩된다")
    fun sourcePayloadPropertiesBinding() {
        contextRunner.run { context ->
            val sourcePayloadProperties = context.getBean(SourcePayloadProperties::class.java)

            assertThat(sourcePayloadProperties.asyncConcurrency).isEqualTo(4)
            assertThat(sourcePayloadProperties.processingTimeout).isEqualTo(Duration.ofMinutes(5))
            assertThat(sourcePayloadProperties.retryDelay).isEqualTo(Duration.ofMinutes(1))
            assertThat(sourcePayloadProperties.maxProcessingAttempts).isEqualTo(3)
            assertThat(sourcePayloadProperties.recoveryFixedDelay).isEqualTo(Duration.ofMinutes(1))
            assertThat(sourcePayloadProperties.recoveryBatchSize).isEqualTo(100)
            assertThat(sourcePayloadProperties.recoveryLockAtLeastFor).isEqualTo(Duration.ofSeconds(5))
            assertThat(sourcePayloadProperties.recoveryLockAtMostFor).isEqualTo(Duration.ofMinutes(5))
        }
    }

    @Test
    @DisplayName("source payload 처리 설정 override 값이 정상적으로 바인딩된다")
    fun sourcePayloadPropertiesOverrideBinding() {
        contextRunner
            .withPropertyValues(
                "mate.source-payload.async-concurrency=2",
                "mate.source-payload.processing-timeout=10m",
                "mate.source-payload.retry-delay=30s",
                "mate.source-payload.max-processing-attempts=5",
                "mate.source-payload.recovery-fixed-delay=2m",
                "mate.source-payload.recovery-batch-size=20",
                "mate.source-payload.recovery-lock-at-least-for=10s",
                "mate.source-payload.recovery-lock-at-most-for=7m",
            ).run { context ->
                val sourcePayloadProperties = context.getBean(SourcePayloadProperties::class.java)

                assertThat(sourcePayloadProperties.asyncConcurrency).isEqualTo(2)
                assertThat(sourcePayloadProperties.processingTimeout).isEqualTo(Duration.ofMinutes(10))
                assertThat(sourcePayloadProperties.retryDelay).isEqualTo(Duration.ofSeconds(30))
                assertThat(sourcePayloadProperties.maxProcessingAttempts).isEqualTo(5)
                assertThat(sourcePayloadProperties.recoveryFixedDelay).isEqualTo(Duration.ofMinutes(2))
                assertThat(sourcePayloadProperties.recoveryBatchSize).isEqualTo(20)
                assertThat(sourcePayloadProperties.recoveryLockAtLeastFor).isEqualTo(Duration.ofSeconds(10))
                assertThat(sourcePayloadProperties.recoveryLockAtMostFor).isEqualTo(Duration.ofMinutes(7))
            }
    }

    @Test
    @DisplayName("source payload 처리 설정은 0 이하 숫자 값을 거부한다")
    fun sourcePayloadPropertiesRejectsNonPositiveNumbers() {
        contextRunner
            .withPropertyValues(
                "mate.source-payload.async-concurrency=0",
                "mate.source-payload.max-processing-attempts=0",
                "mate.source-payload.recovery-batch-size=0",
            ).run { context ->
                assertThat(context).hasFailed()
            }
    }

    @Test
    @DisplayName("source payload 처리 설정은 0 이하 duration 값을 거부한다")
    fun sourcePayloadPropertiesRejectsNonPositiveDurations() {
        contextRunner
            .withPropertyValues(
                "mate.source-payload.processing-timeout=0s",
                "mate.source-payload.retry-delay=0s",
                "mate.source-payload.recovery-fixed-delay=0s",
                "mate.source-payload.recovery-lock-at-least-for=0s",
                "mate.source-payload.recovery-lock-at-most-for=0s",
            ).run { context ->
                assertThat(context).hasFailed()
            }
    }

    @Test
    @DisplayName("source payload recovery lock 최소 시간은 최대 시간보다 클 수 없다")
    fun sourcePayloadPropertiesRejectsInvalidRecoveryLockRange() {
        contextRunner
            .withPropertyValues(
                "mate.source-payload.recovery-lock-at-least-for=10s",
                "mate.source-payload.recovery-lock-at-most-for=5s",
            ).run { context ->
                assertThat(context).hasFailed()
            }
    }
}
