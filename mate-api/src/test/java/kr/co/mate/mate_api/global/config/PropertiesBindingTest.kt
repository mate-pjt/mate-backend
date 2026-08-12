package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationCleanupProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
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
    private val unprofiledContextRunner =
        ApplicationContextRunner()
            .withInitializer(ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration::class.java))
            .withUserConfiguration(AppConfig::class.java)

    private val contextRunner = unprofiledContextRunner.withPropertyValues("spring.profiles.active=local")

    @Test
    @DisplayName("프로필을 명시하지 않으면 개발용 인증 key 없이 시작에 실패한다")
    fun authenticationPropertiesRequireExplicitProfile() {
        unprofiledContextRunner.run { context ->
            assertThat(context).hasFailed()
        }
    }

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

            assertThat(jwtProperties.issuer).isEqualTo("mate-api")
            assertThat(jwtProperties.audience).isEqualTo("mate-web")
            assertThat(jwtProperties.accessTokenValidity).isEqualTo(Duration.ofMinutes(30))
            assertThat(jwtProperties.currentSigningKey().id).isEqualTo("local-access-v1")
            assertThat(jwtProperties.previousVerificationKey()).isNull()
        }
    }

    @Test
    @DisplayName("브라우저 인증 HTTP 설정이 local profile 값으로 바인딩된다")
    fun authenticationHttpPropertiesBinding() {
        contextRunner.run { context ->
            val properties = context.getBean(AuthenticationHttpProperties::class.java)

            assertThat(properties.frontendOrigin).isEqualTo("http://localhost:3000")
            assertThat(properties.refreshCookieSecure).isFalse()
            assertThat(properties.refreshOriginRequired).isFalse()
        }
    }

    @Test
    @DisplayName("인증 cleanup 설정이 bounded 기본값으로 바인딩된다")
    fun authenticationCleanupPropertiesBinding() {
        contextRunner.run { context ->
            val properties = context.getBean(AuthenticationCleanupProperties::class.java)

            assertThat(properties.cron).isEqualTo("0 0 4 * * *")
            assertThat(properties.zone).isEqualTo("UTC")
            assertThat(properties.batchSize).isEqualTo(500)
            assertThat(properties.maxBatchesPerRun).isEqualTo(20)
            assertThat(properties.pendingSendTimeout).isEqualTo(Duration.ofMinutes(15))
            assertThat(properties.challengeRetention).isEqualTo(Duration.ofDays(7))
            assertThat(properties.counterRetention).isEqualTo(Duration.ofHours(48))
            assertThat(properties.sessionRetention).isEqualTo(Duration.ofDays(365))
        }
    }

    @Test
    @DisplayName("인증 cleanup 설정은 batch와 실행 횟수의 하한·상한 위반을 각각 거부한다")
    fun authenticationCleanupPropertiesRejectsBounds() {
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.batch-size=0",
            ).run { context -> assertThat(context).hasFailed() }
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.batch-size=1001",
            ).run { context -> assertThat(context).hasFailed() }
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.max-batches-per-run=0",
            ).run { context -> assertThat(context).hasFailed() }
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.max-batches-per-run=101",
            ).run { context -> assertThat(context).hasFailed() }
    }

    @Test
    @DisplayName("인증 cleanup 설정은 lock 최소 시간이 최대 시간보다 큰 값을 거부한다")
    fun authenticationCleanupPropertiesRejectsInvalidLockRange() {
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.lock-at-least-for=31m",
                "mate.auth.cleanup.lock-at-most-for=30m",
            ).run { context -> assertThat(context).hasFailed() }
    }

    @Test
    @DisplayName("인증 cleanup 설정은 0 duration을 거부한다")
    fun authenticationCleanupPropertiesRejectsZeroDuration() {
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.pending-send-timeout=0s",
            ).run { context -> assertThat(context).hasFailed() }
    }

    @Test
    @DisplayName("인증 cleanup 설정은 잘못된 cron과 timezone을 각각 거부한다")
    fun authenticationCleanupPropertiesRejectsInvalidSchedule() {
        contextRunner
            .withPropertyValues("mate.auth.cleanup.cron=invalid")
            .run { context -> assertThat(context).hasFailed() }
        contextRunner
            .withPropertyValues("mate.auth.cleanup.zone=Not/AZone")
            .run { context -> assertThat(context).hasFailed() }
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
