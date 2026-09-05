package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationCompleteSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationFailureSaveResult
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceKind
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceReadPort
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationFact
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationOutcome
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationProjectionPort
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationRequirementType
import kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeAlertEventDispatchService
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime

class NaraCollectionRunOperationPublicationCoordinatorTest {
    private val collectionRunPort: NaraCollectionRunPort = mock()
    private val evidenceReadPort: BidNoticeUserPublicationEvidenceReadPort = mock()
    private val projectionPort: BidNoticeUserPublicationProjectionPort = mock()
    private val dispatchService: BidNoticeAlertEventDispatchService = mock()
    private val coordinator =
        NaraCollectionRunOperationPublicationCoordinator(
            collectionRunPort,
            evidenceReadPort,
            projectionPort,
            dispatchService,
        )

    @Test
    fun `완료는 raw terminal 저장 뒤 evidence를 읽고 projection한다`() {
        val command = completeCommand()
        val saved = completeResult(duplicate = false)
        val facts = listOf(fact())
        `when`(collectionRunPort.completeOperation(command)).thenReturn(saved)
        `when`(evidenceReadPort.findFacts(command.collectionRunId, command.operation)).thenReturn(facts)
        `when`(projectionPort.project(facts)).thenReturn(setOf(7L))

        val result = coordinator.completeAndProject(command)

        assertThat(result).isSameAs(saved)
        inOrder(collectionRunPort, evidenceReadPort, projectionPort, dispatchService).run {
            verify(collectionRunPort).completeOperation(command)
            verify(evidenceReadPort).findFacts(command.collectionRunId, command.operation)
            verify(projectionPort).project(facts)
            verify(dispatchService).dispatchPublishedNotices(setOf(7L))
        }
    }

    @Test
    fun `실패는 raw terminal 저장 뒤 공고별 실패 evidence를 projection한다`() {
        val command = failureCommand()
        val saved = failureResult(duplicate = false)
        val facts = listOf(fact(outcome = BidNoticeUserPublicationOutcome.FAILED))
        `when`(collectionRunPort.failOperation(command)).thenReturn(saved)
        `when`(evidenceReadPort.findFacts(command.collectionRunId, command.operation)).thenReturn(facts)
        `when`(projectionPort.project(facts)).thenReturn(setOf(7L))

        val result = coordinator.failAndProject(command)

        assertThat(result).isSameAs(saved)
        inOrder(collectionRunPort, evidenceReadPort, projectionPort, dispatchService).run {
            verify(collectionRunPort).failOperation(command)
            verify(evidenceReadPort).findFacts(command.collectionRunId, command.operation)
            verify(projectionPort).project(facts)
            verify(dispatchService).dispatchPublishedNotices(setOf(7L))
        }
    }

    @Test
    fun `terminal replay도 evidence를 다시 읽어 누락된 projection을 복구한다`() {
        val command = completeCommand()
        val facts = listOf(fact())
        `when`(collectionRunPort.completeOperation(command)).thenReturn(completeResult(duplicate = true))
        `when`(evidenceReadPort.findFacts(command.collectionRunId, command.operation)).thenReturn(facts)
        `when`(projectionPort.project(facts)).thenReturn(setOf(7L))

        val result = coordinator.completeAndProject(command)

        assertThat(result.duplicate).isTrue()
        verify(evidenceReadPort).findFacts(command.collectionRunId, command.operation)
        verify(projectionPort).project(facts)
        verify(dispatchService).dispatchPublishedNotices(setOf(7L))
    }

    @Test
    fun `검증된 evidence가 없으면 빈 projection을 요청하지 않는다`() {
        val command = failureCommand()
        `when`(collectionRunPort.failOperation(command)).thenReturn(failureResult(duplicate = true))
        `when`(evidenceReadPort.findFacts(command.collectionRunId, command.operation)).thenReturn(emptyList())

        val result = coordinator.failAndProject(command)

        assertThat(result.duplicate).isTrue()
        verify(evidenceReadPort).findFacts(command.collectionRunId, command.operation)
        verify(projectionPort, never()).project(emptyList())
    }

    private fun completeCommand() =
        NaraCollectionRunOperationCompleteSaveCommand(
            collectionRunId = 41L,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
            completedAt = AT,
        )

    private fun failureCommand() =
        NaraCollectionRunOperationFailureSaveCommand(
            collectionRunId = 41L,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
            errorCode = "NARA_FAILURE",
            errorMessage = "수집 실패",
            failedAt = AT,
        )

    private fun completeResult(duplicate: Boolean) =
        NaraCollectionRunOperationCompleteSaveResult(
            collectionRunId = 41L,
            runStatus = NaraCollectionRunStatus.COMPLETED,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
            operationStatus = NaraCollectionRunOperationStatus.COMPLETED,
            totalNoticeCount = 1,
            hasRowsCount = 1,
            noRowsCount = 0,
            failedCount = 0,
            duplicate = duplicate,
        )

    private fun failureResult(duplicate: Boolean) =
        NaraCollectionRunOperationFailureSaveResult(
            collectionRunId = 41L,
            runStatus = NaraCollectionRunStatus.FAILED,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
            operationStatus = NaraCollectionRunOperationStatus.FAILED,
            skippedOperations = emptyList(),
            abortedOperations = emptyList(),
            duplicate = duplicate,
        )

    private fun fact(outcome: BidNoticeUserPublicationOutcome = BidNoticeUserPublicationOutcome.HAS_ROWS) =
        BidNoticeUserPublicationFact(
            bidNoticeId = 7L,
            requirementType = BidNoticeUserPublicationRequirementType.LICENSE_LIMIT,
            outcome = outcome,
            evidenceKind = BidNoticeUserPublicationEvidenceKind.ENRICHMENT_STATUS,
            evidenceCollectionRunId = 41L,
            sourceAttemptedAt = AT,
        )

    private companion object {
        val AT: OffsetDateTime = OffsetDateTime.parse("2026-09-03T10:00:00+09:00")
    }
}
