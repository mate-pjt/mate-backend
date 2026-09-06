package kr.co.mate.mate_api.adapter.input.scheduler.matchedbidemail

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailProcessResult
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ProcessMatchedBidEmailCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ProcessMatchedBidEmailUseCase
import kr.co.mate.mate_api.global.config.properties.MatchedBidEmailProperties
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.Scheduled

class MatchedBidEmailSchedulerTest {
    private val success = MatchedBidEmailProcessResult(1, 0, 0, 1, 1, 0, 0, 0, false)
    private val calls = mutableListOf<ProcessMatchedBidEmailCommand>()
    private var result = success
    private val useCase =
        object : ProcessMatchedBidEmailUseCase {
            override fun process(command: ProcessMatchedBidEmailCommand): MatchedBidEmailProcessResult {
                calls.add(command)
                return result
            }
        }
    private val runner =
        ApplicationContextRunner()
            .withUserConfiguration(Binding::class.java, MatchedBidEmailScheduler::class.java)
            .withBean(ProcessMatchedBidEmailUseCase::class.java, { useCase })

    @Test
    fun `기본 disabled는 주소 없이 생성되고 명시 enabled일 때만 scheduler가 typed 입력을 만든다`() {
        runner.run {
            assertThat(it).hasNotFailed()
            assertThat(it).doesNotHaveBean(MatchedBidEmailScheduler::class.java)
        }
        runner
            .withPropertyValues(
                "mate.matched-bid-email.scheduler-enabled=true",
                "mate.matched-bid-email.origin=https://example.com",
                "mate.matched-bid-email.from=sender@example.com",
            ).run {
                assertThat(it).hasNotFailed()
                val scheduler = it.getBean(MatchedBidEmailScheduler::class.java)
                scheduler.daily()
                scheduler.recover()
                assertThat(calls).hasSize(2)
                assertThat(calls[0]).isSameAs(calls[1])
                assertThat(calls[0].origin.value).isEqualTo("https://example.com")
                assertThat(calls[0].limits.cleanupCount).isEqualTo(25)
            }
    }

    @Test
    fun `고정 KST 아침과 1분 복구는 같은 ShedLock 이름을 사용한다`() {
        val daily = MatchedBidEmailScheduler::class.java.getMethod("daily")
        val recovery = MatchedBidEmailScheduler::class.java.getMethod("recover")
        assertThat(daily.getAnnotation(Scheduled::class.java).cron).isEqualTo("0 30 8 * * *")
        assertThat(daily.getAnnotation(Scheduled::class.java).zone).isEqualTo("Asia/Seoul")
        assertThat(recovery.getAnnotation(Scheduled::class.java).fixedDelayString).isEqualTo("PT1M")
        assertThat(recovery.getAnnotation(SchedulerLock::class.java).name).isEqualTo(daily.getAnnotation(SchedulerLock::class.java).name)
    }

    @Test
    fun `부분 실패는 동일한 안전 집계를 WARN으로 기록하고 성공은 INFO다`() {
        val logger = LoggerFactory.getLogger(MatchedBidEmailScheduler::class.java) as Logger
        val appender =
            ListAppender<ILoggingEvent>().also {
                it.start()
                logger.addAppender(it)
            }
        val scheduler = MatchedBidEmailScheduler(useCase, MatchedBidEmailProperties(true, "https://example.com", "sender@example.com"))
        try {
            scheduler.daily()
            listOf(
                success.copy(stageFailed = 1),
                success.copy(preparationFailed = 1),
                success.copy(failureRecordingFailed = 1),
                success.copy(deliveryFailed = 1),
            ).forEach {
                result = it
                scheduler.recover()
            }
            assertThat(appender.list.map { it.level }).containsExactly(Level.INFO, Level.WARN, Level.WARN, Level.WARN, Level.WARN)
            assertThat(appender.list.map { it.formattedMessage }).allSatisfy {
                assertThat(it).contains("recorded=1").doesNotContain("sender@example.com", "https://example.com")
            }
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(MatchedBidEmailProperties::class)
    class Binding
}
