package kr.co.mate.mate_api.adapter.input.scheduler.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.ProcessCompanyDocumentOcrUseCase
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class CompanyDocumentOcrSchedulerTest {
    private val useCase = mock(ProcessCompanyDocumentOcrUseCase::class.java)
    private val scheduler = CompanyDocumentOcrScheduler(useCase)

    @Test
    fun `한 tick은 OCR job을 한 번 처리한다`() {
        scheduler.process()

        verify(useCase).processNext()
    }

    @Test
    fun `OCR worker 예외는 scheduler 밖으로 전파하지 않는다`() {
        `when`(useCase.processNext()).thenThrow(IllegalStateException("민감한 OCR 원문"))

        scheduler.process()

        verify(useCase).processNext()
    }
}
