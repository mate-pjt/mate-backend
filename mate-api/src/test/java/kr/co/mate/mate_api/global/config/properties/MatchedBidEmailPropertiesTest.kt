package kr.co.mate.mate_api.global.config.properties

import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailProcessLimits
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Configuration
import java.time.Duration

class MatchedBidEmailPropertiesTest {
    private val runner = ApplicationContextRunner().withUserConfiguration(Binding::class.java)

    @Test
    fun `disabled는 origin 없이 시작하고 enabled는 유효한 origin 주소를 요구한다`() {
        runner.run {
            assertThat(it).hasNotFailed()
            assertThat(it.getBean(MatchedBidEmailProperties::class.java).schedulerEnabled).isFalse()
        }
        runner.withPropertyValues("mate.matched-bid-email.scheduler-enabled=true").run { assertThat(it).hasFailed() }
        runner
            .withPropertyValues(
                "mate.matched-bid-email.scheduler-enabled=true",
                "mate.matched-bid-email.origin=https://example.com/path",
                "mate.matched-bid-email.from=sender@example.com",
            ).run { assertThat(it).hasFailed() }
    }

    @Test
    fun `nested 실행한도는 Boot binder가 시간 단위와 함께 실제 입력 타입에 전달한다`() {
        runner
            .withPropertyValues(
                "mate.matched-bid-email.scheduler-enabled=true",
                "mate.matched-bid-email.origin=https://example.com",
                "mate.matched-bid-email.from=sender@example.com",
                "mate.matched-bid-email.limits.delivery-count=7",
                "mate.matched-bid-email.limits.lock-timeout=150ms",
            ).run {
                assertThat(it).hasNotFailed()
                val limits = it.getBean(MatchedBidEmailProperties::class.java).limits
                assertThat(limits.deliveryCount).isEqualTo(7)
                assertThat(limits.lockTimeout).isEqualTo(Duration.ofMillis(150))
                assertThat(limits.candidateChunkSize).isEqualTo(100)
                assertThat(limits.cleanupCount).isEqualTo(25)
            }
    }

    @Test
    fun `양수 상한 및 DB 실행예산 lease 관계가 잘못되면 거부한다`() {
        listOf<() -> Unit>(
            { MatchedBidEmailProcessLimits(accountCount = 0) },
            { MatchedBidEmailProcessLimits(accountCount = 1001) },
            { MatchedBidEmailProcessLimits(preparationCount = 1001) },
            { MatchedBidEmailProcessLimits(deliveryCount = 101) },
            { MatchedBidEmailProcessLimits(cleanupCount = 0) },
            { MatchedBidEmailProcessLimits(cleanupCount = 1001) },
            { MatchedBidEmailProcessLimits(candidateChunkSize = 1001) },
            { MatchedBidEmailProcessLimits(maxMimeBytes = 5242881) },
            { MatchedBidEmailProcessLimits(completionAttempts = 4) },
            { MatchedBidEmailProcessLimits(executionBudget = Duration.ofSeconds(31)) },
            { MatchedBidEmailProcessLimits(lockTimeout = Duration.ZERO) },
            { MatchedBidEmailProcessLimits(lockTimeout = Duration.ofSeconds(11)) },
            {
                MatchedBidEmailProcessLimits(statementTimeout = Duration.ofSeconds(31))
            },
            { MatchedBidEmailProcessLimits(lease = Duration.ofSeconds(29)) },
            {
                MatchedBidEmailProcessLimits(staleSending = Duration.ofSeconds(59))
            },
            { MatchedBidEmailProcessLimits(staleSending = Duration.ofMinutes(11)) },
        ).forEach { assertThrows<IllegalArgumentException> { it() } }
        runner.withPropertyValues("mate.matched-bid-email.limits.delivery-count=0").run { assertThat(it).hasFailed() }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(MatchedBidEmailProperties::class)
    class Binding
}
