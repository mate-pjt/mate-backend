package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.boot.task.SimpleAsyncTaskExecutorBuilder
import org.springframework.core.task.TaskRejectedException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class AsyncConfigTest {
    @Test
    @DisplayName("source payload executor는 source-payload prefix의 virtual thread에서 작업을 실행한다")
    fun sourcePayloadTaskExecutor_executesOnPrefixedVirtualThread() {
        val executor = createExecutor(asyncConcurrency = 1)
        val threadName = AtomicReference<String>()
        val virtualThread = AtomicBoolean(false)
        val completed = CountDownLatch(1)

        executor.execute {
            threadName.set(Thread.currentThread().name)
            virtualThread.set(Thread.currentThread().isVirtual)
            completed.countDown()
        }

        assertThat(completed.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(threadName.get()).startsWith("source-payload-")
        assertThat(virtualThread.get()).isTrue()
    }

    @Test
    @DisplayName("source payload executor는 concurrency limit에 도달하면 추가 작업을 거부한다")
    fun sourcePayloadTaskExecutor_concurrencyLimitReached_rejectsAdditionalTask() {
        val executor = createExecutor(asyncConcurrency = 1)
        val firstTaskStarted = CountDownLatch(1)
        val releaseFirstTask = CountDownLatch(1)

        executor.execute {
            firstTaskStarted.countDown()
            releaseFirstTask.await(5, TimeUnit.SECONDS)
        }

        assertThat(firstTaskStarted.await(5, TimeUnit.SECONDS)).isTrue()
        assertThatThrownBy {
            executor.execute {}
        }.isInstanceOf(TaskRejectedException::class.java)

        releaseFirstTask.countDown()
    }

    private fun createExecutor(asyncConcurrency: Int) =
        AsyncConfig().sourcePayloadTaskExecutor(
            builder = SimpleAsyncTaskExecutorBuilder(),
            properties = SourcePayloadProperties(asyncConcurrency = asyncConcurrency),
        )
}
