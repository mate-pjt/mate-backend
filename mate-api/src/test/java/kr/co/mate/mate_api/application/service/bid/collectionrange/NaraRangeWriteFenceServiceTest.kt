package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRunWriteLink
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteLinkagePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteTransactionMode
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

class NaraRangeWriteFenceServiceTest {
    private val links = mock(NaraRangeWriteLinkagePort::class.java)
    private val attempts = mock(NaraRangeAttemptPort::class.java)
    private val reservations = mock(NaraRangeReservationPort::class.java)
    private val operations = mock(NaraCollectionRunOperationAcceptancePort::class.java)
    private val coverage = mock(NaraCollectionCoveragePort::class.java)
    private val service = NaraRangeWriteFenceService(links, attempts, reservations, operations, coverage, Clock.systemUTC())

    @BeforeEach fun transactionMetadata() {
        TransactionSynchronizationManager.initSynchronization()
        TransactionSynchronizationManager.setActualTransactionActive(true)
        `when`(links.transactionMode()).thenReturn(NaraRangeWriteTransactionMode(true, false, false))
    }

    @AfterEach fun clear() {
        TransactionSynchronizationManager.clearSynchronization()
        TransactionSynchronizationManager.clear()
    }

    @Test fun `default null Spring isolation delegates to actual JDBC RC mode`() {
        assertThat(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()).isNull()
        val context = service.beginForRun(null, null)
        assertThat(context.ownership).isNull()
        service.verifyBeforeFinish(context)
        verifyNoInteractions(attempts, reservations, operations, coverage)
    }

    @Test fun `wrong JDBC isolation or either readonly indicator refuses even standalone`() {
        for (mode in listOf(
            NaraRangeWriteTransactionMode(false, false, false),
            NaraRangeWriteTransactionMode(true, true, false),
            NaraRangeWriteTransactionMode(true, false, true),
        )) {
            `when`(links.transactionMode()).thenReturn(mode)
            assertThat(error { service.beginForRun(null, null) }).isEqualTo(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
        }
        `when`(links.transactionMode()).thenReturn(NaraRangeWriteTransactionMode(true, false, false))
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true)
        assertThat(error { service.beginForRun(null, null) }).isEqualTo(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
    }

    @Test fun `missing reserved binding is corruption not legacy while actual ordinary unbound run is legacy`() {
        val run = NaraRangeRunWriteLink(7, null, null, true, null, null, null, NaraCollectionRunStatus.RUNNING)
        `when`(links.findRunLink(7)).thenReturn(run)
        assertThat(error { service.beginForRun(7, null) }).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        `when`(links.findRunLink(7)).thenReturn(run.copy(reservedRunKey = false))
        assertThat(service.beginForRun(7, null).ownership).isNull()
    }

    @Test fun `context from a finished synchronization cannot be reused`() {
        val context = service.beginForRun(null, null)
        TransactionSynchronizationManager.clearSynchronization()
        TransactionSynchronizationManager.initSynchronization()
        assertThat(error { service.verifyBeforeFinish(context) }).isEqualTo(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
    }

    private fun error(action: () -> Unit) = assertThrows<MateException> { action() }.errorCode
}
