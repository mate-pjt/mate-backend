package kr.co.mate.mate_api.adapter.input.scheduler.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.ProcessAccountBusinessConnectionEnrichmentUseCase
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.scheduling.annotation.Scheduled

class AccountBusinessConnectionEnrichmentSchedulerTest {
    private val useCase = mock(ProcessAccountBusinessConnectionEnrichmentUseCase::class.java)
    private val scheduler = AccountBusinessConnectionEnrichmentScheduler(useCase)

    @Test
    fun `한 scheduler tick은 worker use case를 한 번 호출한다`() {
        scheduler.process()

        verify(useCase).processNext()
    }

    @Test
    fun `worker 예외는 scheduler 밖으로 전파하지 않는다`() {
        `when`(useCase.processNext()).thenThrow(IllegalStateException("민감한 원문"))

        scheduler.process()

        verify(useCase).processNext()
    }

    @Test
    fun `scheduler는 설정형 fixed delay와 bounded ShedLock을 사용한다`() {
        val method = AccountBusinessConnectionEnrichmentScheduler::class.java.getDeclaredMethod("process")
        val scheduled = requireNotNull(method.getAnnotation(Scheduled::class.java))
        val lock = requireNotNull(method.getAnnotation(SchedulerLock::class.java))

        assertThat(scheduled.fixedDelayString).isEqualTo("\${mate.account-business-connection.enrichment-job.fixed-delay:1s}")
        assertThat(lock.name).isEqualTo("accountBusinessConnectionEnrichmentWorkerLock")
        assertThat(lock.lockAtLeastFor).isEqualTo("\${mate.account-business-connection.enrichment-job.lock-at-least-for:100ms}")
        assertThat(lock.lockAtMostFor).isEqualTo("\${mate.account-business-connection.enrichment-job.lock-at-most-for:6m}")
    }
}
