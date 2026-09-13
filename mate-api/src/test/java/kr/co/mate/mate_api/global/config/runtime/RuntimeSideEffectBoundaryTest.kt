package kr.co.mate.mate_api.global.config.runtime

import kr.co.mate.mate_api.global.config.SchedulerConfig
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.mock
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor
import javax.sql.DataSource

class RuntimeSideEffectBoundaryTest {
    @ParameterizedTest
    @ValueSource(strings = ["dev", "local", "test"])
    fun `non production creates no scheduled tasks and needs no Airflow credentials`(profile: String) {
        SsmConfigDataTestSupport(profile).use { fixture ->
            fixture.run(SchedulerProbeConfiguration::class.java).use { context ->
                assertThat(context.getBeansOfType(ScheduledAnnotationBeanPostProcessor::class.java)).isEmpty()
                assertThat(context.getBeansOfType(SchedulerConfig::class.java)).isEmpty()
                assertThat(context.getBean(AirflowProperties::class.java).enabled).isFalse()
                if (profile == "dev") {
                    assertThat(context.getBean(AirflowProperties::class.java).authToken).isBlank()
                }
            }
        }
    }

    @Test
    fun `prod schedules tasks with auxiliary profile and preserves operational mail`() {
        SsmConfigDataTestSupport("prod").use { fixture ->
            fixture.values["mate.api.airflow.base-url"] = "http://airflow.test.invalid"
            fixture.values["mate.api.airflow.auth-token"] = "synthetic-token"
            fixture.run(SchedulerProbeConfiguration::class.java, activeProfiles = arrayOf("prod", "observability")).use { context ->
                val processors = context.getBeansOfType(ScheduledAnnotationBeanPostProcessor::class.java).values
                assertThat(processors).hasSize(1)
                assertThat(processors.single().scheduledTasks).hasSize(1)
                assertThat(context.getBean(AirflowProperties::class.java).enabled).isTrue()
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["mate.runtime.scheduling-enabled=true", "mate.api.airflow.enabled=true"])
    fun `non production refuses execution overrides that enable external workers`(property: String) {
        SsmConfigDataTestSupport().use { fixture ->
            assertThatThrownBy { fixture.run(properties = listOf(property)).close() }
                .hasStackTraceContaining("비운영 런타임 설정 오류")
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "spring.mail.host=smtp.production.invalid", "spring.mail.port=587", "spring.mail.protocol=smtps",
            "spring.mail.username=production-user", "spring.mail.password=SECRET-SMTP-PASSWORD",
            "spring.mail.properties.mail.smtp.auth=true", "spring.mail.properties.mail.smtp.host=smtp.production.invalid",
            "spring.mail.properties.mail.smtp.proxy.host=proxy.production.invalid",
        ],
    )
    fun `test SMTP cannot be redirected or authenticated to production`(property: String) {
        SsmConfigDataTestSupport().use { fixture ->
            assertThatThrownBy { fixture.run(properties = listOf(property)).close() }
                .hasStackTraceContaining("비운영 런타임 설정 오류")
                .isInstanceOfSatisfying(Throwable::class.java) {
                    assertThat(it.stackTraceToString()).doesNotContain("SECRET-SMTP-PASSWORD")
                }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["prod", "local", "test"])
    fun `dev cannot activate another environment profile`(other: String) {
        SsmConfigDataTestSupport().use { fixture ->
            assertThatThrownBy { fixture.run(activeProfiles = arrayOf("dev", other)).close() }
                .hasStackTraceContaining("프로필")
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import(SchedulerConfig::class, ScheduledProbe::class)
    @EnableConfigurationProperties(AirflowProperties::class)
    class SchedulerProbeConfiguration {
        @Bean
        fun dataSource(): DataSource = mock(DataSource::class.java)
    }

    class ScheduledProbe {
        @Scheduled(initialDelay = 3600000, fixedDelay = 3600000)
        fun tick() = Unit
    }
}
