package kr.co.mate.mate_api.global.config.properties

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Configuration
import java.time.Duration

class BidDeadlineReminderPropertiesTest {
    @Test
    fun `maximum lease must exceed run budget plus transaction allowance`() {
        assertThrows<IllegalArgumentException> { BidDeadlineReminderProperties(lockAtMostFor = Duration.ofSeconds(30)) }
        assertThat(
            BidDeadlineReminderProperties(lockAtMostFor = Duration.ofMillis(30001)).lockAtMostFor,
        ).isEqualTo(Duration.ofMillis(30001))
    }

    @Test
    fun `nonpositive delays invalid lease order and unbounded batch values fail`() {
        assertThrows<IllegalArgumentException> { BidDeadlineReminderProperties(fixedDelay = Duration.ZERO) }
        assertThrows<IllegalArgumentException> { BidDeadlineReminderProperties(lockAtLeastFor = Duration.ZERO) }
        assertThrows<IllegalArgumentException> { BidDeadlineReminderProperties(lockAtLeastFor = Duration.ofMinutes(5)) }
        assertThrows<IllegalArgumentException> { BidDeadlineReminderProperties(candidateLimit = 51) }
        assertThrows<IllegalArgumentException> { BidDeadlineReminderProperties(recipientBatchSize = 201) }
        assertThrows<IllegalArgumentException> { BidDeadlineReminderProperties(transactionTimeoutMillis = 20001) }
        assertThrows<IllegalArgumentException> { BidDeadlineReminderProperties(lockTimeoutMillis = 10001) }
    }

    @Test
    fun `Spring duration binding applies validation even when scheduler is disabled`() {
        val runner = ApplicationContextRunner().withUserConfiguration(PropertiesConfiguration::class.java)
        runner
            .withPropertyValues(
                "mate.bid-deadline-reminder.scheduler-enabled=false",
                "mate.bid-deadline-reminder.fixed-delay=15s",
                "mate.bid-deadline-reminder.lock-at-most-for=1m",
            ).run { context ->
                assertThat(context).hasNotFailed()
                val properties = context.getBean(BidDeadlineReminderProperties::class.java)
                assertThat(properties.schedulerEnabled).isFalse()
                assertThat(properties.fixedDelay).isEqualTo(Duration.ofSeconds(15))
                assertThat(properties.lockAtMostFor).isEqualTo(Duration.ofMinutes(1))
            }
        runner
            .withPropertyValues(
                "mate.bid-deadline-reminder.scheduler-enabled=false",
                "mate.bid-deadline-reminder.lock-at-most-for=30s",
            ).run { context -> assertThat(context).hasFailed() }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(BidDeadlineReminderProperties::class)
    class PropertiesConfiguration
}
