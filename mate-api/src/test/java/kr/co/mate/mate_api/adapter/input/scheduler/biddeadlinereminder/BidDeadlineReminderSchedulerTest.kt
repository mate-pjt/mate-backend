package kr.co.mate.mate_api.adapter.input.scheduler.biddeadlinereminder

import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderRunResult
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.ProcessBidDeadlineRemindersUseCase
import kr.co.mate.mate_api.global.config.properties.BidDeadlineReminderProperties
import net.javacrumbs.shedlock.core.LockConfiguration
import net.javacrumbs.shedlock.core.LockProvider
import net.javacrumbs.shedlock.core.SimpleLock
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.Scheduled
import java.time.Duration
import java.util.Optional

@ExtendWith(OutputCaptureExtension::class)
class BidDeadlineReminderSchedulerTest {
    private val useCase = mock(ProcessBidDeadlineRemindersUseCase::class.java)
    private val provider = mock(LockProvider::class.java)
    private val runner =
        ApplicationContextRunner()
            .withBean(ProcessBidDeadlineRemindersUseCase::class.java, { useCase })
            .withBean(LockProvider::class.java, { provider })
            .withUserConfiguration(LockConfigurationForTest::class.java, BidDeadlineReminderScheduler::class.java)

    @Test
    fun `scheduler is enabled by default and explicit false removes only its trigger`() {
        runner.run { context ->
            assertThat(context).hasSingleBean(BidDeadlineReminderScheduler::class.java)
            assertThat(context.getBean(BidDeadlineReminderProperties::class.java).schedulerEnabled).isTrue()
            verifyNoInteractions(useCase)
        }
        runner.withPropertyValues("mate.bid-deadline-reminder.scheduler-enabled=false").run { context ->
            assertThat(context).doesNotHaveBean(BidDeadlineReminderScheduler::class.java)
            assertThat(context).hasSingleBean(ProcessBidDeadlineRemindersUseCase::class.java)
            assertThat(context.getBean(BidDeadlineReminderProperties::class.java).schedulerEnabled).isFalse()
        }
    }

    @Test
    fun `test profile loads repository YAML false and removes scheduler bean`() {
        runner
            .withInitializer(ConfigDataApplicationContextInitializer())
            .withPropertyValues("spring.profiles.active=test")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.environment.activeProfiles).contains("test")
                // 실제 import된 YAML의 값을 확인해 테스트 속성 주입으로 회귀가 가려지지 않게 한다.
                val yamlValues =
                    context.environment.propertySources
                        .filter { it.name.contains("config/application-api.yml") }
                        .mapNotNull { it.getProperty("mate.bid-deadline-reminder.scheduler-enabled") }
                assertThat(yamlValues).containsExactly(false)
                assertThat(context.environment.getProperty("mate.bid-deadline-reminder.scheduler-enabled", Boolean::class.java))
                    .isFalse()
                assertThat(context.getBean(BidDeadlineReminderProperties::class.java).schedulerEnabled).isFalse()
                assertThat(context).doesNotHaveBean(BidDeadlineReminderScheduler::class.java)
                assertThat(context).hasSingleBean(ProcessBidDeadlineRemindersUseCase::class.java)
                verifyNoInteractions(useCase, provider)
            }
    }

    @Test
    fun `local profile loads repository YAML and keeps scheduler enabled`() {
        runner
            .withInitializer(ConfigDataApplicationContextInitializer())
            .withPropertyValues("spring.profiles.active=local")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.environment.activeProfiles).contains("local").doesNotContain("test")
                assertThat(context.environment.propertySources.map { it.name })
                    .anyMatch { it.contains("config/application-api.yml") }
                assertThat(context.getBean(BidDeadlineReminderProperties::class.java).schedulerEnabled).isTrue()
                assertThat(context).hasSingleBean(BidDeadlineReminderScheduler::class.java)
                verifyNoInteractions(useCase, provider)
            }
    }

    @Test
    fun `explicit true overrides repository test profile false and enables scheduler`() {
        runner
            .withInitializer(ConfigDataApplicationContextInitializer())
            .withPropertyValues("spring.profiles.active=test", "mate.bid-deadline-reminder.scheduler-enabled=true")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.environment.activeProfiles).contains("test")
                val yamlValues =
                    context.environment.propertySources
                        .filter { it.name.contains("config/application-api.yml") }
                        .mapNotNull { it.getProperty("mate.bid-deadline-reminder.scheduler-enabled") }
                assertThat(yamlValues).containsExactly(false)
                assertThat(context.environment.getProperty("mate.bid-deadline-reminder.scheduler-enabled", Boolean::class.java))
                    .isTrue()
                assertThat(context.getBean(BidDeadlineReminderProperties::class.java).schedulerEnabled).isTrue()
                assertThat(context).hasSingleBean(BidDeadlineReminderScheduler::class.java)
                verifyNoInteractions(useCase, provider)
            }
    }

    @Test
    fun `ShedLock proxy skips a denied acquisition`() {
        `when`(provider.lock(any(LockConfiguration::class.java))).thenReturn(Optional.empty())
        runner.run { context ->
            context.getBean(BidDeadlineReminderScheduler::class.java).process()
            verifyNoInteractions(useCase)
        }
    }

    @Test
    fun `ShedLock proxy uses configured durations and releases after committed result`(output: CapturedOutput) {
        val lock = mock(SimpleLock::class.java)
        `when`(provider.lock(any(LockConfiguration::class.java))).thenReturn(Optional.of(lock))
        `when`(useCase.processDue()).thenReturn(BidDeadlineReminderRunResult(2, 3, 1, 0))
        runner
            .withPropertyValues(
                "mate.bid-deadline-reminder.fixed-delay=12s",
                "mate.bid-deadline-reminder.lock-at-least-for=2s",
                "mate.bid-deadline-reminder.lock-at-most-for=2m",
            ).run { context ->
                context.getBean(BidDeadlineReminderScheduler::class.java).process()
                verify(useCase).processDue()
                verify(lock).unlock()
                val captor = ArgumentCaptor.forClass(LockConfiguration::class.java)
                verify(provider).lock(captor.capture())
                assertThat(captor.value.name).isEqualTo("bidDeadlineReminderWorkerLock")
                assertThat(captor.value.lockAtLeastFor).isEqualTo(Duration.ofSeconds(2))
                assertThat(captor.value.lockAtMostFor).isEqualTo(Duration.ofMinutes(2))
                assertThat(output.all).contains("createdNotifications=3", "failedBatches=0")
            }
    }

    @Test
    fun `partial failure and unexpected failure log no exception payload and release the lock`(output: CapturedOutput) {
        val lock = mock(SimpleLock::class.java)
        `when`(provider.lock(any(LockConfiguration::class.java))).thenReturn(Optional.of(lock))
        `when`(useCase.processDue())
            .thenReturn(BidDeadlineReminderRunResult(2, 1, 0, 1))
            .thenThrow(IllegalStateException("sensitive-sql-token-body"))
        runner.run { context ->
            val scheduler = context.getBean(BidDeadlineReminderScheduler::class.java)
            scheduler.process()
            scheduler.process()
            verify(lock, org.mockito.Mockito.times(2)).unlock()
            assertThat(
                output.all,
            ).contains("bid_deadline_reminder_run_partial_failure", "failedBatches=1", "exceptionType=IllegalStateException")
                .doesNotContain("sensitive-sql-token-body")
        }
    }

    @Test
    fun `annotation defaults agree with validated properties`() {
        val method = BidDeadlineReminderScheduler::class.java.getDeclaredMethod("process")
        val scheduled = method.getAnnotation(Scheduled::class.java)
        val lock = method.getAnnotation(SchedulerLock::class.java)
        assertThat(scheduled.fixedDelayString).isEqualTo("\${mate.bid-deadline-reminder.fixed-delay:10s}")
        assertThat(lock.name).isEqualTo("bidDeadlineReminderWorkerLock")
        assertThat(lock.lockAtLeastFor).isEqualTo("\${mate.bid-deadline-reminder.lock-at-least-for:1s}")
        assertThat(lock.lockAtMostFor).isEqualTo("\${mate.bid-deadline-reminder.lock-at-most-for:5m}")
        val defaults = BidDeadlineReminderProperties()
        assertThat(defaults.fixedDelay).isEqualTo(Duration.ofSeconds(10))
        assertThat(defaults.lockAtLeastFor).isEqualTo(Duration.ofSeconds(1))
        assertThat(defaults.lockAtMostFor).isEqualTo(Duration.ofMinutes(5))
    }

    // 자동 타이머 없이 실제 ShedLock Spring 프록시만 검증한다. DB 경쟁은 이 테스트의 주장이 아니다.
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(BidDeadlineReminderProperties::class)
    @EnableSchedulerLock(defaultLockAtMostFor = "5m")
    class LockConfigurationForTest
}
