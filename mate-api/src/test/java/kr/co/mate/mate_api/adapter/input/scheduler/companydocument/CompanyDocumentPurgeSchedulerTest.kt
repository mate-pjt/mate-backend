package kr.co.mate.mate_api.adapter.input.scheduler.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.ProcessCompanyDocumentPurgeUseCase
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.scheduling.annotation.Scheduled

class CompanyDocumentPurgeSchedulerTest {
    private val useCase = mock(ProcessCompanyDocumentPurgeUseCase::class.java)
    private val scheduler = CompanyDocumentPurgeScheduler(useCase)

    @Test
    fun `한 tick은 만료 문서 purge use case를 한 번 호출한다`() {
        scheduler.process()

        verify(useCase).processNext()
    }

    @Test
    fun `worker 예외 원문은 scheduler 밖으로 전파하지 않는다`() {
        `when`(useCase.processNext()).thenThrow(IllegalStateException("private-bucket/private-key"))

        scheduler.process()

        verify(useCase).processNext()
    }

    @Test
    fun `scheduler는 cleanup property와 bounded ShedLock을 사용한다`() {
        val method = CompanyDocumentPurgeScheduler::class.java.getDeclaredMethod("process")
        val scheduled = requireNotNull(method.getAnnotation(Scheduled::class.java))
        val lock = requireNotNull(method.getAnnotation(SchedulerLock::class.java))

        assertThat(scheduled.fixedDelayString).isEqualTo("\${mate.company-document.cleanup.fixed-delay:1m}")
        assertThat(lock.name).isEqualTo("companyDocumentPurgeWorkerLock")
        assertThat(lock.lockAtLeastFor).isEqualTo("\${mate.company-document.cleanup.lock-at-least-for:100ms}")
        assertThat(lock.lockAtMostFor).isEqualTo("\${mate.company-document.cleanup.lock-at-most-for:15m}")
    }
}
