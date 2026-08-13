package kr.co.mate.mate_api.adapter.input.scheduler.businessverification

import kr.co.mate.mate_api.application.port.input.companyregistration.ProcessBusinessRegistrationVerificationUseCase
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class BusinessRegistrationVerificationSchedulerTest {
    private val useCase = mock(ProcessBusinessRegistrationVerificationUseCase::class.java)
    private val scheduler = BusinessRegistrationVerificationScheduler(useCase)

    @Test
    fun `한 tick은 공식 검증 job을 한 번 처리한다`() {
        scheduler.process()

        verify(useCase).processNext()
    }

    @Test
    fun `공식 API worker 예외는 scheduler 밖으로 전파하지 않는다`() {
        `when`(useCase.processNext()).thenThrow(IllegalStateException("민감한 공식 API 원문"))

        scheduler.process()

        verify(useCase).processNext()
    }
}
