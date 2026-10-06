package kr.co.mate.mate_api.global.config.runtime

import kr.co.mate.mate_api.adapter.out.airflow.AirflowAccessTokenProvider
import kr.co.mate.mate_api.adapter.out.airflow.AirflowManualCollectionClient
import kr.co.mate.mate_api.adapter.out.airflow.AirflowPurchaseItemManualCollectionClient
import kr.co.mate.mate_api.adapter.out.airflow.AirflowRangeCollectionClient
import kr.co.mate.mate_api.adapter.out.airflow.AirflowTokenClient
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchWork
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.global.config.SchedulerConfig
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import kr.co.mate.mate_api.global.exception.MateException
import okhttp3.mockwebserver.MockWebServer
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
import java.time.Clock
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

class RuntimeSideEffectBoundaryTest {
    @ParameterizedTest
    @ValueSource(strings = ["dev", "test"])
    fun `real Airflow beans are lazy and non production blocks both authentication and DAG requests`(profile: String) {
        MockWebServer().use { server ->
            server.start()
            SsmConfigDataTestSupport(profile).use { fixture ->
                fixture.values["mate.api.airflow.base-url"] = server.url("/").toString()
                fixture.values["mate.api.airflow.username"] = "synthetic-user"
                fixture.values["mate.api.airflow.password"] = "synthetic-password"
                fixture.run(SchedulerProbeConfiguration::class.java).use { context ->
                    assertThat(context.getBeansOfType(AirflowAccessTokenProvider::class.java)).hasSize(1)
                    assertThat(server.requestCount).isZero()
                    assertThatThrownBy {
                        context
                            .getBean(
                                AirflowManualCollectionClient::class.java,
                            ).trigger(1)
                    }.isInstanceOf(MateException::class.java)
                    assertThatThrownBy {
                        context.getBean(AirflowPurchaseItemManualCollectionClient::class.java).trigger(1, 1)
                    }.isInstanceOf(MateException::class.java)
                    val work =
                        NaraRangeDispatchWork(1, 2, 3, "mate_range_attempt_3", UUID.randomUUID(), NaraRangeDispatchAction.POST, Instant.MAX)
                    NaraRangeDispatchAction.entries.forEach { action ->
                        assertThatThrownBy { context.getBean(AirflowRangeCollectionClient::class.java).execute(work.copy(action = action)) }
                            .isInstanceOf(MateException::class.java)
                    }
                    assertThat(server.requestCount).isZero()
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["dev", "test"])
    fun `non production creates no scheduled tasks and needs no Airflow credentials`(profile: String) {
        SsmConfigDataTestSupport(profile).use { fixture ->
            fixture.run(SchedulerProbeConfiguration::class.java).use { context ->
                assertThat(context.getBeansOfType(ScheduledAnnotationBeanPostProcessor::class.java)).isEmpty()
                assertThat(context.getBeansOfType(SchedulerConfig::class.java)).isEmpty()
                assertThat(context.getBean(AirflowProperties::class.java).enabled).isFalse()
                if (profile == "dev") {
                    assertThat(context.getBean(AirflowProperties::class.java).username).isBlank()
                    assertThat(context.getBean(AirflowProperties::class.java).password).isBlank()
                }
            }
        }
    }

    @Test
    fun `prod schedules tasks with auxiliary profile and preserves operational mail`() {
        SsmConfigDataTestSupport("prod").use { fixture ->
            fixture.values["mate.api.airflow.base-url"] = "https://airflow.test.invalid"
            fixture.values["mate.api.airflow.username"] = "synthetic-user"
            fixture.values["mate.api.airflow.password"] = "synthetic-password"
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
    @Import(
        SchedulerConfig::class,
        ScheduledProbe::class,
        AirflowTokenClient::class,
        AirflowAccessTokenProvider::class,
        AirflowManualCollectionClient::class,
        AirflowPurchaseItemManualCollectionClient::class,
        AirflowRangeCollectionClient::class,
    )
    @EnableConfigurationProperties(AirflowProperties::class)
    class SchedulerProbeConfiguration {
        @Bean
        fun clock(): Clock = Clock.systemUTC()

        @Bean
        fun dataSource(): DataSource = mock(DataSource::class.java)
    }

    class ScheduledProbe {
        @Scheduled(initialDelay = 3600000, fixedDelay = 3600000)
        fun tick() = Unit
    }
}
