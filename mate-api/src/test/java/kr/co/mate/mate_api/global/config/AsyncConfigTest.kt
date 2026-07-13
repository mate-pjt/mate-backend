package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.core.task.TaskRejectedException
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class AsyncConfigTest {
    @Test
    @DisplayName("원문 처리 실행기는 고정 worker의 platform thread에서 작업을 실행한다")
    fun sourcePayloadTaskExecutor_executesOnPrefixedPlatformThread() {
        val executor = createExecutor(asyncConcurrency = 1, queueCapacity = 1)
        val threadName = AtomicReference<String>()
        val virtualThread = AtomicBoolean(false)
        val completed = CountDownLatch(1)

        try {
            executor.execute {
                threadName.set(Thread.currentThread().name)
                virtualThread.set(Thread.currentThread().isVirtual)
                completed.countDown()
            }

            assertThat(completed.await(5, TimeUnit.SECONDS)).isTrue()
            assertThat(threadName.get()).startsWith("source-payload-")
            assertThat(virtualThread.get()).isFalse()
        } finally {
            executor.shutdown()
        }
    }

    @Test
    @DisplayName("원문 처리 실행기는 worker와 bounded queue가 모두 차면 추가 작업을 거부한다")
    fun sourcePayloadTaskExecutor_workerAndQueueFull_rejectsAdditionalTask() {
        val executor = createExecutor(asyncConcurrency = 1, queueCapacity = 1)
        val firstTaskStarted = CountDownLatch(1)
        val releaseFirstTask = CountDownLatch(1)

        try {
            executor.execute {
                firstTaskStarted.countDown()
                releaseFirstTask.await(5, TimeUnit.SECONDS)
            }

            assertThat(firstTaskStarted.await(5, TimeUnit.SECONDS)).isTrue()
            executor.execute {}
            assertThatThrownBy { executor.execute {} }
                .isInstanceOf(TaskRejectedException::class.java)
        } finally {
            releaseFirstTask.countDown()
            executor.shutdown()
        }
    }

    private fun createExecutor(
        asyncConcurrency: Int,
        queueCapacity: Int,
    ): ThreadPoolTaskExecutor =
        AsyncConfig().sourcePayloadTaskExecutor(
            properties =
                SourcePayloadProperties(
                    asyncConcurrency = asyncConcurrency,
                    asyncQueueCapacity = queueCapacity,
                ),
        ) as ThreadPoolTaskExecutor
}
