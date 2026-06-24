package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadRecoveryResult
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadRecoveryUseCase
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class SourcePayloadRecoverySchedulerTest {
    @Test
    @DisplayName("scheduler는 recovery use case를 한 번 호출한다")
    fun recoverSourcePayloads_callsRecoveryUseCase() {
        val useCase = mock(SourcePayloadRecoveryUseCase::class.java)
        val scheduler = SourcePayloadRecoveryScheduler(useCase)
        `when`(useCase.recover()).thenReturn(SourcePayloadRecoveryResult(2, 2, 0))

        scheduler.recoverSourcePayloads()

        verify(useCase, times(1)).recover()
    }

    @Test
    @DisplayName("recovery use case 예외가 발생해도 scheduler 메서드는 예외를 다시 던지지 않는다")
    fun recoverSourcePayloads_failure_doesNotRethrow() {
        val useCase = mock(SourcePayloadRecoveryUseCase::class.java)
        val scheduler = SourcePayloadRecoveryScheduler(useCase)
        doThrow(RuntimeException("boom")).`when`(useCase).recover()

        scheduler.recoverSourcePayloads()

        verify(useCase, times(1)).recover()
    }
}
