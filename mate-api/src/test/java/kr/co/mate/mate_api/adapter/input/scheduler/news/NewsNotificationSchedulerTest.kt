package kr.co.mate.mate_api.adapter.input.scheduler.news

import kr.co.mate.mate_api.application.port.input.news.ProcessNewsNotificationsUseCase
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.scheduling.annotation.Scheduled

class NewsNotificationSchedulerTest {
    private val useCase = mock(ProcessNewsNotificationsUseCase::class.java)
    private val scheduler = NewsNotificationScheduler(useCase)

    @Test
    fun `주기마다 대기 중인 소식 한 건의 처리를 요청한다`() {
        `when`(useCase.processNext()).thenReturn(true)

        scheduler.process()

        verify(useCase).processNext()
        val method = NewsNotificationScheduler::class.java.getDeclaredMethod("process")
        assertThat(method.getAnnotation(Scheduled::class.java)).isNotNull
        assertThat(method.getAnnotation(SchedulerLock::class.java).name).isEqualTo("newsNotificationWorkerLock")
    }

    @Test
    fun `처리가 실패해도 예외를 밖으로 던지지 않아 다음 주기에 다시 시도한다`() {
        `when`(useCase.processNext()).thenThrow(IllegalStateException("db down"))

        assertThatCode { scheduler.process() }.doesNotThrowAnyException()
    }
}
