package kr.co.mate.mate_api.adapter.input.scheduler.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.ProcessCompanyDocumentObjectCleanupUseCase
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class CompanyDocumentObjectCleanupSchedulerTest {
    private val useCase = mock(ProcessCompanyDocumentObjectCleanupUseCase::class.java)
    private val scheduler = CompanyDocumentObjectCleanupScheduler(useCase)

    @Test
    fun `한 tick은 object cleanup을 한 번 처리한다`() {
        scheduler.process()

        verify(useCase).processNext()
    }

    @Test
    fun `cleanup worker 예외는 scheduler 밖으로 전파하지 않는다`() {
        `when`(useCase.processNext()).thenThrow(IllegalStateException("private-bucket/private-key"))

        scheduler.process()

        verify(useCase).processNext()
    }
}
