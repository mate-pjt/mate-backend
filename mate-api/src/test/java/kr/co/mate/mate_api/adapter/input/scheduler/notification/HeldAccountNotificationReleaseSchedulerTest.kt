package kr.co.mate.mate_api.adapter.input.scheduler.notification

import kr.co.mate.mate_api.application.port.input.notification.ReleaseHeldAccountNotificationsUseCase
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.scheduling.annotation.Scheduled

class HeldAccountNotificationReleaseSchedulerTest {
    private val useCase = mock(ReleaseHeldAccountNotificationsUseCase::class.java)
    private val scheduler = HeldAccountNotificationReleaseScheduler(useCase)

    @Test
    fun `공개할 알림이 있든 없든 공개 처리를 한 번씩 요청한다`() {
        `when`(useCase.releaseDue()).thenReturn(3, 0)

        scheduler.release()
        scheduler.release()

        verify(useCase, times(2)).releaseDue()
    }

    @Test
    fun `공개 처리가 실패해도 예외를 밖으로 던지지 않아 다음 주기에 다시 시도한다`() {
        `when`(useCase.releaseDue()).thenThrow(IllegalStateException("db down"))

        assertThatCode { scheduler.release() }.doesNotThrowAnyException()
        verify(useCase).releaseDue()
    }

    @Test
    fun `주기와 공유 잠금 설정을 설정값에서 읽는다`() {
        val method = HeldAccountNotificationReleaseScheduler::class.java.getDeclaredMethod("release")
        val scheduled = requireNotNull(method.getAnnotation(Scheduled::class.java))
        val lock = requireNotNull(method.getAnnotation(SchedulerLock::class.java))

        assertThat(scheduled.fixedDelayString).isEqualTo("\${mate.held-account-notification-release.fixed-delay:30s}")
        assertThat(lock.name).isEqualTo("heldAccountNotificationReleaseLock")
    }
}
