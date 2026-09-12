package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchWork
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchOutcome
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Instant
import java.util.UUID

class NaraRangeDispatchCoordinatorTest {
    private val tx = mock(NaraRangeDispatchTransactions::class.java)
    private val port = mock(NaraRangeDispatchPort::class.java)
    private val coordinator = NaraRangeDispatchCoordinator(tx, port)
    private val work = NaraRangeDispatchWork(1, 2, 3, "mate_range_attempt_3", UUID.randomUUID(), NaraRangeDispatchAction.GET, Instant.now())

    @Test fun `reservation precedes exactly one outbound call and its result is finalized`() {
        `when`(tx.reserve(2)).thenReturn(work)
        `when`(port.execute(work)).thenAnswer {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()
            NaraRangeDispatchOutcome.UNKNOWN
        }
        assertThat(coordinator.dispatch(2)).isTrue()
        val order = inOrder(tx, port)
        order.verify(tx).reserve(2)
        order.verify(port).execute(work)
        order.verify(tx).finish(work, NaraRangeDispatchOutcome.UNKNOWN)
        verifyNoMoreInteractions(port)
    }

    @Test fun `no reservation makes no external call`() {
        assertThat(coordinator.dispatch(2)).isFalse()
        verifyNoInteractions(port)
    }

    @Test fun `ambient transaction rejected before reserving or calling HTTP`() {
        TransactionSynchronizationManager.setActualTransactionActive(true)
        try {
            assertThrows<IllegalStateException> { coordinator.dispatch(2) }
            verifyNoInteractions(tx, port)
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false)
        }
    }
}
