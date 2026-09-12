package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRecoveryResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRecoveryUseCase
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class NaraRangeRecoverySchedulerTest {
    @Test fun `failed tick is isolated and next tick still invokes recovery exactly once`() {
        val useCase = mock(NaraRangeRecoveryUseCase::class.java)
        `when`(useCase.recover())
            .thenThrow(IllegalStateException("synthetic recovery failure"))
            .thenReturn(NaraRangeRecoveryResult(1, 0, 0))
        val scheduler = NaraRangeRecoveryScheduler(useCase)
        assertDoesNotThrow { scheduler.recover() }
        assertDoesNotThrow { scheduler.recover() }
        verify(useCase, times(2)).recover()
    }
}
