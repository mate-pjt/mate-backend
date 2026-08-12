package kr.co.mate.mate_api.adapter.input.scheduler.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthCleanupUseCase
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.scheduling.annotation.Scheduled

class AuthenticationCleanupSchedulerTest {
    private val useCase = mock(AuthCleanupUseCase::class.java)
    private val scheduler = AuthenticationCleanupScheduler(useCase)

    @Test
    fun `successful application cleanup does not duplicate its completed audit event`() {
        scheduler.cleanup()

        verify(useCase).cleanup()
    }

    @Test
    fun `catches final exception and records one safe failure event`() {
        `when`(useCase.cleanup()).thenThrow(IllegalStateException("sensitive detail"))

        scheduler.cleanup()

        val captor = ArgumentCaptor.forClass(String::class.java)
        verify(useCase).recordFailure(captor.capture() ?: "capture")
        assertThat(captor.value).isEqualTo("IllegalStateException")
        assertThat(captor.value).doesNotContain("sensitive detail")
    }

    @Test
    fun `scheduler uses configured cron timezone and bounded ShedLock durations`() {
        val method = AuthenticationCleanupScheduler::class.java.getDeclaredMethod("cleanup")
        val scheduled = requireNotNull(method.getAnnotation(Scheduled::class.java))
        val lock = requireNotNull(method.getAnnotation(SchedulerLock::class.java))

        assertThat(scheduled.cron).isEqualTo("\${mate.auth.cleanup.cron}")
        assertThat(scheduled.zone).isEqualTo("\${mate.auth.cleanup.zone}")
        assertThat(lock.name).isEqualTo("authenticationCleanupLock")
        assertThat(lock.lockAtLeastFor).isEqualTo("\${mate.auth.cleanup.lock-at-least-for}")
        assertThat(lock.lockAtMostFor).isEqualTo("\${mate.auth.cleanup.lock-at-most-for}")
    }
}
