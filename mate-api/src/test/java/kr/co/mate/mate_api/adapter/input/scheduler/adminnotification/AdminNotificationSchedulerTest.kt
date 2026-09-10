package kr.co.mate.mate_api.adapter.input.scheduler.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRunResult
import kr.co.mate.mate_api.application.port.input.adminnotification.ProcessAdminNotificationsUseCase
import kr.co.mate.mate_api.global.config.properties.AdminNotificationProperties
import net.javacrumbs.shedlock.core.LockConfiguration
import net.javacrumbs.shedlock.core.LockProvider
import net.javacrumbs.shedlock.core.SimpleLock
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Configuration
import java.time.Duration
import java.util.Optional

class AdminNotificationSchedulerTest {
    private val worker = mock(ProcessAdminNotificationsUseCase::class.java)
    private val provider = mock(LockProvider::class.java)
    private val runner =
        ApplicationContextRunner()
            .withBean(ProcessAdminNotificationsUseCase::class.java, { worker })
            .withBean(LockProvider::class.java, { provider })
            .withUserConfiguration(Locks::class.java, AdminNotificationScheduler::class.java)

    @Test
    fun scheduler_repositoryTestYaml_disablesTriggerWithoutOverride() {
        runner.withInitializer(ConfigDataApplicationContextInitializer()).withPropertyValues("spring.profiles.active=test").run { context ->
            assertThat(context).hasNotFailed()
            val yaml =
                context.environment.propertySources
                    .filter {
                        it.name.contains("config/application-api.yml")
                    }.mapNotNull { it.getProperty("mate.admin-notification.scheduler-enabled") }
            // 원본 default 문서도 함께 로드되지만 우선순위가 높은 test 문서의 false가 실제 값이어야 한다.
            assertThat(yaml.first()).isEqualTo(false)
            assertThat(context.environment.getProperty("mate.admin-notification.scheduler-enabled", Boolean::class.java)).isFalse()
            assertThat(context).doesNotHaveBean(AdminNotificationScheduler::class.java)
            assertThat(context.getBean(AdminNotificationProperties::class.java).schedulerEnabled).isFalse()
            verifyNoInteractions(worker, provider)
        }
    }

    @Test
    fun scheduler_defaultEnabledAndExplicitOff_preserveUseCase() {
        runner.run { context ->
            assertThat(context).hasSingleBean(AdminNotificationScheduler::class.java)
            assertThat(context.getBean(AdminNotificationProperties::class.java).fixedDelay).isEqualTo(Duration.ofSeconds(10))
        }
        runner.withPropertyValues("mate.admin-notification.scheduler-enabled=false").run { context ->
            assertThat(context).doesNotHaveBean(AdminNotificationScheduler::class.java)
            assertThat(context).hasSingleBean(ProcessAdminNotificationsUseCase::class.java)
        }
    }

    @Test
    fun scheduler_deniedShedLock_skipsWorkerThroughProxy() {
        `when`(provider.lock(any(LockConfiguration::class.java))).thenReturn(Optional.empty())
        runner.run { context ->
            context.getBean(AdminNotificationScheduler::class.java).process()
            verifyNoInteractions(worker)
        }
    }

    @Test
    fun scheduler_configuredDurations_resolvesSpelAndUnlocks() {
        val lock = mock(SimpleLock::class.java)
        `when`(provider.lock(any(LockConfiguration::class.java))).thenReturn(Optional.of(lock))
        `when`(worker.processDue()).thenReturn(AdminNotificationRunResult(1, 2, 0, 0))
        runner
            .withPropertyValues(
                "mate.admin-notification.lock-at-least-for=2s",
                "mate.admin-notification.lock-at-most-for=2m",
            ).run { context ->
                context.getBean(AdminNotificationScheduler::class.java).process()
                verify(worker).processDue()
                verify(lock).unlock()
                val captor = ArgumentCaptor.forClass(LockConfiguration::class.java)
                verify(provider).lock(captor.capture())
                assertThat(captor.value.name).isEqualTo("adminNotificationWorkerLock")
                assertThat(captor.value.lockAtLeastFor).isEqualTo(Duration.ofSeconds(2))
                assertThat(captor.value.lockAtMostFor).isEqualTo(Duration.ofMinutes(2))
            }
    }

    @Test
    fun scheduler_workerFailure_unlocksAndAllowsNextInvocation() {
        val lock = mock(SimpleLock::class.java)
        `when`(provider.lock(any(LockConfiguration::class.java))).thenReturn(Optional.of(lock))
        `when`(worker.processDue())
            .thenThrow(IllegalStateException("synthetic-worker-failure"))
            .thenReturn(AdminNotificationRunResult(1, 1, 0, 0))
        runner.run { context ->
            val scheduler = context.getBean(AdminNotificationScheduler::class.java)
            scheduler.process()
            verify(lock).unlock()
            scheduler.process()
            verify(worker, org.mockito.Mockito.times(2)).processDue()
            verify(lock, org.mockito.Mockito.times(2)).unlock()
        }
    }

    @Test
    fun scheduler_realTimerRegistration_resolvesTypedDefaultAndOverride() {
        `when`(provider.lock(any(LockConfiguration::class.java))).thenReturn(Optional.empty())
        for (seconds in listOf(10L, 12L)) {
            val configured = if (seconds == 10L) runner else runner.withPropertyValues("mate.admin-notification.fixed-delay=12s")
            configured.withUserConfiguration(Timers::class.java).run { context ->
                assertThat(context).hasNotFailed()
                val processor = context.getBean(org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor::class.java)
                val task = processor.scheduledTasks.single().task as org.springframework.scheduling.config.FixedDelayTask
                assertThat(task.intervalDuration).isEqualTo(Duration.ofSeconds(seconds))
            }
        }
    }

    @Configuration(proxyBeanMethods = false)
    @org.springframework.scheduling.annotation.EnableScheduling
    class Timers

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AdminNotificationProperties::class)
    @EnableSchedulerLock(defaultLockAtMostFor = "5m")
    class Locks
}
