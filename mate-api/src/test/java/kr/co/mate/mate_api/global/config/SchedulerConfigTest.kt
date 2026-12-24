package kr.co.mate.mate_api.global.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.TaskScheduler
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

class SchedulerConfigTest {
    @Test
    fun `외부 응답을 기다리는 예약 작업이 여럿이어도 다른 예약 작업은 제때 돈다`() {
        ApplicationContextRunner()
            .withPropertyValues("mate.runtime.scheduling-enabled=true")
            .withBean(DataSource::class.java, { mock(DataSource::class.java) })
            .withUserConfiguration(SchedulerConfig::class.java, WebSocketSchedulerFixture::class.java)
            .run { context ->
                assertThat(context).hasNotFailed()
                val jobs = context.getBean(BlockingJobs::class.java)
                try {
                    assertThat(jobs.blocked.await(5, TimeUnit.SECONDS)).isTrue()
                    assertThat(jobs.quickJobRan.await(5, TimeUnit.SECONDS)).isTrue()
                    assertThat(jobs.quickJobThread).startsWith("mate-scheduled-")
                } finally {
                    jobs.release.countDown()
                }
            }
    }

    /** 운영에서 WebSocket broker가 만드는 스케줄러와 이름·크기를 맞춘다. */
    @Configuration(proxyBeanMethods = false)
    class WebSocketSchedulerFixture {
        @Bean
        fun messageBrokerTaskScheduler(): TaskScheduler =
            ThreadPoolTaskScheduler().apply {
                poolSize = 2
                setThreadNamePrefix("MessageBroker-")
            }

        @Bean
        fun blockingJobs() = BlockingJobs()
    }

    class BlockingJobs {
        val blocked = CountDownLatch(2)
        val release = CountDownLatch(1)
        val quickJobRan = CountDownLatch(1)

        @Volatile
        var quickJobThread: String? = null

        @Scheduled(fixedDelay = 60_000)
        fun firstExternalCall() = waitForRelease()

        @Scheduled(fixedDelay = 60_000)
        fun secondExternalCall() = waitForRelease()

        @Scheduled(fixedDelay = 60_000, initialDelay = 300)
        fun quickJob() {
            quickJobThread = Thread.currentThread().name
            quickJobRan.countDown()
        }

        private fun waitForRelease() {
            blocked.countDown()
            release.await(20, TimeUnit.SECONDS)
        }
    }
}
