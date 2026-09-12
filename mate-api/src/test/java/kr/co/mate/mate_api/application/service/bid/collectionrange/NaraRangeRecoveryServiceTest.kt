package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`

class NaraRangeRecoveryServiceTest {
    private val tx = mock(NaraRangeRecoveryTransactions::class.java)
    private val dispatch = mock(NaraRangeDispatchCoordinator::class.java)
    private val service = NaraRangeRecoveryService(tx, dispatch, NaraRangeCollectionProperties(enabled = true, dispatchEnabled = true))

    @Test fun `default off does not inspect or dispatch any target`() {
        assertThat(NaraRangeRecoveryService(tx, dispatch, NaraRangeCollectionProperties()).recover().httpCalls).isZero()
        verifyNoInteractions(tx, dispatch)
    }

    @Test fun `expiry first and at most ten outbound attempts even when result saving throws`() {
        `when`(tx.candidates(true)).thenReturn(listOf(101L))
        `when`(tx.candidates(false)).thenReturn((1L..100L).toList())
        `when`(tx.advance(101, true)).thenReturn(true)
        (1L..10L).forEach { `when`(dispatch.dispatch(it)).thenThrow(IllegalStateException("test result persistence failure")) }
        val result = service.recover()
        assertThat(result.closed).isEqualTo(1)
        assertThat(result.httpCalls).isZero()
        val order = inOrder(tx, dispatch)
        order.verify(tx).candidates(true)
        order.verify(tx).advance(101, true)
        order.verify(tx).candidates(false)
        (1L..10L).forEach { verify(dispatch).dispatch(it) }
        verify(dispatch, never()).dispatch(11)
    }

    @Test fun `successful calls count neither source success nor new attempts implicitly`() {
        `when`(tx.candidates(false)).thenReturn(listOf(1, 2, 3))
        `when`(dispatch.dispatch(1)).thenReturn(true)
        `when`(tx.advance(2, false)).thenReturn(true)
        val result = service.recover()
        assertThat(result.inspected).isEqualTo(3)
        assertThat(result.closed).isEqualTo(1)
        assertThat(result.httpCalls).isEqualTo(1)
        verify(dispatch, never()).dispatch(2)
    }
}
