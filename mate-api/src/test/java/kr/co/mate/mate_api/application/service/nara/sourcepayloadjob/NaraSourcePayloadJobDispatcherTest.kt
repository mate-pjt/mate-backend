package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.core.task.SimpleAsyncTaskExecutor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class NaraSourcePayloadJobDispatcherTest {
    @Test
    @DisplayName("Dispatcher는 원문 JSON 전체가 아니라 Job ID만 실행기에 전달한다")
    fun dispatch_submitsJobIdToExecutor() {
        val executor = SimpleAsyncTaskExecutor()
        val coordinator = mock(NaraSourcePayloadJobCoordinator::class.java)
        val completed = CountDownLatch(1)
        doAnswer {
            completed.countDown()
            null
        }.`when`(coordinator).process(42L)
        val dispatcher = NaraSourcePayloadJobDispatcher(executor, coordinator)

        dispatcher.dispatch(42L)
        assert(completed.await(5, TimeUnit.SECONDS))

        verify(coordinator).process(42L)
    }
}
