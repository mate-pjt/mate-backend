package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFinalizationContextPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOtherWinnerPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPageEvidencePort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultProjectionPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSummaryDiscoveryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultWholeSetPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultOtherWinner
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultPageEvidenceCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarNoRowsCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarProjectionCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultTerminalFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultWholeSetFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultExecutionKey
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultLockedTarget
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultProjectionApplyResult
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultProjectionOutcome
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultSourcePayloadRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultWholeSetFinalizeResult
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultWholeSetOutcome
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetStage
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningProgress
import kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeResultAlertEventRecordingService
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureContext
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticeResultSourcePayloadJobFinalizerTest {
    private val jobPort = mock(NaraSourcePayloadProcessingJobPort::class.java)
    private val sourcePort = mock(BidNoticeResultSourcePayloadPort::class.java)
    private val contextPort = mock(BidNoticeResultFinalizationContextPort::class.java)
    private val evidencePort = mock(BidNoticeResultPageEvidencePort::class.java)
    private val projectionPort = mock(BidNoticeResultProjectionPort::class.java)
    private val otherWinnerPort = mock(BidNoticeResultOtherWinnerPort::class.java)
    private val discoveryPort = mock(BidNoticeResultSummaryDiscoveryPort::class.java)
    private val wholeSetPort = mock(BidNoticeResultWholeSetPort::class.java)
    private val alertEventRecordingService = mock(BidNoticeResultAlertEventRecordingService::class.java)
    private val commandMapper = mock(BidNoticeResultPersistenceCommandMapper::class.java)
    private val fingerprint = mock(BidNoticeResultContentFingerprint::class.java)
    private val finalizer =
        BidNoticeResultSourcePayloadJobFinalizer(
            jobPort,
            sourcePort,
            contextPort,
            evidencePort,
            projectionPort,
            otherWinnerPort,
            discoveryPort,
            wholeSetPort,
            alertEventRecordingService,
            commandMapper,
            fingerprint,
            kr.co.mate.mate_api.application.service.nara.sourcepayloadjob
                .normalizationOnlyWriteGuard(),
        )
    private val json = JsonMapper.builder().build()

    @Test
    @DisplayName("processing token 소유권을 잃었으면 어떤 결과도 쓰지 않고 false를 반환한다")
    fun finalize_staleProcessingToken_returnsFalseWithoutWrites() {
        val claim = claim()

        val finalized = finalizer.finalize(claim, mock(BidNoticeResultSourcePayloadPreparedResult::class.java))

        assertThat(finalized).isFalse()
        verifyNoInteractions(sourcePort, contextPort, evidencePort, projectionPort, discoveryPort, wholeSetPort)
    }

    @Test
    @DisplayName("token을 잠근 뒤 원문을 찾을 수 없으면 영구 실패한다")
    fun finalize_lockedClaimWithoutSource_throwsPermanentException() {
        val claim = claim()
        val prepared = mock(BidNoticeResultSourcePayloadPreparedResult::class.java)
        `when`(prepared.sourcePayloadId).thenReturn(99)
        `when`(jobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)

        val exception = assertThrows<NaraSourcePayloadJobPermanentException> { finalizer.finalize(claim, prepared) }

        assertThat(exception.message).contains("원문을 잠글 수 없습니다")
        verifyNoInteractions(contextPort, evidencePort, projectionPort, discoveryPort, wholeSetPort)
    }

    @ParameterizedTest
    @CsvSource("2,0,PROCESSED", "1,1,PARTIALLY_PROCESSED", "0,2,FAILED")
    fun `정상 page 확정은 처리 건수에 맞는 Job 종료 상태와 개찰 발견 증거를 함께 저장한다`(
        succeeded: Int,
        failed: Int,
        expectedStatus: NaraSourcePayloadJobStatus,
    ) {
        val claim = claim(itemCount = succeeded + failed)
        val source = source(itemCount = succeeded + failed)
        val page = page(succeeded, failed)
        val prepared = BidNoticeResultSourcePayloadPreparedResult(source.id, source.itemCount, page, NOW)
        val evidence = mock(BidNoticeResultPageEvidenceCommand::class.java)
        val projection = openingProjection(source)
        val resolved = BidNoticeResultResolvedPage(evidence, listOf(projection), succeeded, failed, 0)
        `when`(jobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        `when`(sourcePort.findForUpdate(source.id)).thenReturn(source)
        `when`(commandMapper.noticeKeys(page)).thenReturn(emptySet())
        `when`(contextPort.findActiveNoticesForUpdate(emptySet())).thenReturn(emptyMap())
        `when`(commandMapper.map(source, page, null, emptyMap(), NOW)).thenReturn(resolved)
        `when`(projectionPort.apply(projection))
            .thenReturn(BidNoticeResultProjectionOutcome(BidNoticeResultProjectionApplyResult.APPLIED, emptySet()))
        val completeCommand =
            NaraSourcePayloadJobCompleteCommand(
                claim.jobId,
                claim.processingToken,
                expectedStatus,
                succeeded + failed,
                succeeded,
                failed,
                0,
                NOW,
            )
        `when`(jobPort.complete(completeCommand)).thenReturn(true)

        assertThat(finalizer.finalize(claim, prepared)).isTrue()

        verify(evidencePort).save(evidence)
        verify(projectionPort).apply(projection)
        verify(discoveryPort).record(projection)
        verify(jobPort).complete(completeCommand)
        verifyNoInteractions(wholeSetPort)
    }

    @Test
    fun `direct 낙찰 0건은 결과 상태와 target을 NO_DATA로 확정한다`() {
        val operation = BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_CNSTWK
        val source = directSource(operation, itemCount = 0)
        val target = lockedTarget(operation, resultId = null)
        val page = directPage(operation, NaraBidResultEnvelopeStatus.NO_ROWS)
        val prepared = BidNoticeResultSourcePayloadPreparedResult(source.id, 0, page, NOW)
        val evidence = mock(BidNoticeResultPageEvidenceCommand::class.java)
        val resolved = BidNoticeResultResolvedPage(evidence, emptyList(), 0, 0, 0)
        val noRows = BidNoticeResultScalarNoRowsCommand(source.id, target.id, operation, source.fetchedAt, NOW, FP, emptyList())
        val complete =
            NaraSourcePayloadJobCompleteCommand(1, claim(0).processingToken, NaraSourcePayloadJobStatus.PROCESSED, 0, 0, 0, 0, NOW)
        stubLocked(source, target, page, resolved, itemCount = 0)
        `when`(contextPort.findTargetResultIdsForUpdate(target.id)).thenReturn(emptyList())
        `when`(fingerprint.create(listOf("SCALAR_NO_ROWS", operation, target.id, emptyList<Long>()))).thenReturn(FP)
        `when`(projectionPort.applyNoRows(noRows))
            .thenReturn(BidNoticeResultProjectionOutcome(BidNoticeResultProjectionApplyResult.APPLIED, emptySet()))
        `when`(jobPort.complete(complete)).thenReturn(true)
        `when`(wholeSetPort.finalizeIfReady(BidNoticeResultWholeSetFinalizeCommand(target.id, operation, NOW)))
            .thenReturn(BidNoticeResultWholeSetOutcome(BidNoticeResultWholeSetFinalizeResult.NOT_APPLICABLE, emptySet()))
        `when`(contextPort.markTargetNoData(target.id, NOW)).thenReturn(true)

        assertThat(finalizer.finalize(claim(0), prepared)).isTrue()

        verify(projectionPort).applyNoRows(noRows)
        verify(contextPort).markTargetNoData(target.id, NOW)
    }

    @Test
    fun `whole-set 완결성 충돌은 Job 완료 후 영구 실패로 승격한다`() {
        val operation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT
        val source = directSource(operation, itemCount = 0)
        val target = lockedTarget(operation, resultId = 77)
        val page = directPage(operation, NaraBidResultEnvelopeStatus.HAS_ROWS, classification = "1", rebid = "001")
        val prepared = BidNoticeResultSourcePayloadPreparedResult(source.id, 0, page, NOW)
        val resolved = BidNoticeResultResolvedPage(mock(BidNoticeResultPageEvidenceCommand::class.java), emptyList(), 0, 0, 0)
        val complete =
            NaraSourcePayloadJobCompleteCommand(1, claim(0).processingToken, NaraSourcePayloadJobStatus.PROCESSED, 0, 0, 0, 0, NOW)
        stubLocked(source, target, page, resolved, itemCount = 0)
        `when`(jobPort.complete(complete)).thenReturn(true)
        `when`(wholeSetPort.finalizeIfReady(BidNoticeResultWholeSetFinalizeCommand(target.id, operation, NOW)))
            .thenReturn(BidNoticeResultWholeSetOutcome(BidNoticeResultWholeSetFinalizeResult.CONTRACT_CONFLICT, emptySet()))

        assertThat(assertThrows<NaraSourcePayloadJobPermanentException> { finalizer.finalize(claim(0), prepared) }.message)
            .contains("완결성 계약")
    }

    @Test
    fun `scalar와 전체 저장에서 같은 완료 ID가 나오면 중복을 제거해 한 번 기록한다`() {
        val operation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT
        val source = directSource(operation, itemCount = 1)
        val target = lockedTarget(operation, resultId = 77)
        val page = directPage(operation, NaraBidResultEnvelopeStatus.HAS_ROWS, classification = "1", rebid = "001")
        val prepared = BidNoticeResultSourcePayloadPreparedResult(source.id, 1, page, NOW)
        val first = openingProjection(source)
        val second = first.copy(sourceItemIndex = 1, resultKey = first.resultKey.copy(bidClassificationNo = "2"))
        val resolved = BidNoticeResultResolvedPage(mock(BidNoticeResultPageEvidenceCommand::class.java), listOf(first, second), 1, 0, 0)
        val complete =
            NaraSourcePayloadJobCompleteCommand(1, claim(1).processingToken, NaraSourcePayloadJobStatus.PROCESSED, 1, 1, 0, 0, NOW)
        stubLocked(source, target, page, resolved, itemCount = 1)
        `when`(projectionPort.apply(first))
            .thenReturn(BidNoticeResultProjectionOutcome(BidNoticeResultProjectionApplyResult.APPLIED, setOf(101, 102)))
        `when`(projectionPort.apply(second))
            .thenReturn(BidNoticeResultProjectionOutcome(BidNoticeResultProjectionApplyResult.APPLIED, setOf(102)))
        `when`(jobPort.complete(complete)).thenReturn(true)
        `when`(wholeSetPort.finalizeIfReady(BidNoticeResultWholeSetFinalizeCommand(target.id, operation, NOW)))
            .thenReturn(BidNoticeResultWholeSetOutcome(BidNoticeResultWholeSetFinalizeResult.APPLIED, setOf(102, 103)))

        assertThat(finalizer.finalize(claim(1), prepared)).isTrue()

        verify(alertEventRecordingService).recordCompletedResults(setOf(101, 102, 103), NOW)
    }

    @Test
    fun `낙찰 결과를 반영했을 때만 함께 낙찰된 업체를 바꾼다`() {
        val source = source(itemCount = 2)
        val page = page(2, 0)
        val prepared = BidNoticeResultSourcePayloadPreparedResult(source.id, 2, page, NOW)
        val applied = awardProjection(source, "1")
        val outdated = awardProjection(source, "2")
        val others = listOf(BidNoticeResultOtherWinner("둘째 낙찰사", "2222222222", null, null, null, null, null, null))
        val resolved =
            BidNoticeResultResolvedPage(
                mock(BidNoticeResultPageEvidenceCommand::class.java),
                listOf(applied, outdated),
                2,
                0,
                0,
                mapOf(applied to others, outdated to others),
            )
        val complete =
            NaraSourcePayloadJobCompleteCommand(1, claim(2).processingToken, NaraSourcePayloadJobStatus.PROCESSED, 2, 2, 0, 0, NOW)
        `when`(jobPort.findClaimForUpdate(claim(2).jobId, claim(2).processingToken)).thenReturn(claim(2))
        `when`(sourcePort.findForUpdate(source.id)).thenReturn(source)
        `when`(commandMapper.noticeKeys(page)).thenReturn(emptySet())
        `when`(contextPort.findActiveNoticesForUpdate(emptySet())).thenReturn(emptyMap())
        `when`(commandMapper.map(source, page, null, emptyMap(), NOW)).thenReturn(resolved)
        `when`(projectionPort.apply(applied))
            .thenReturn(BidNoticeResultProjectionOutcome(BidNoticeResultProjectionApplyResult.APPLIED, emptySet()))
        `when`(projectionPort.apply(outdated))
            .thenReturn(BidNoticeResultProjectionOutcome(BidNoticeResultProjectionApplyResult.SUPERSEDED, emptySet()))
        `when`(jobPort.complete(complete)).thenReturn(true)

        assertThat(finalizer.finalize(claim(2), prepared)).isTrue()

        verify(otherWinnerPort).replace(applied.resultKey, others, NOW)
        verifyNoMoreInteractions(otherWinnerPort)
    }

    private fun awardProjection(
        source: BidNoticeResultSourcePayloadRecord,
        classificationNo: String,
    ) = BidNoticeResultScalarProjectionCommand.FinalAward(
        source.id,
        null,
        source.sourceOperation,
        NOW,
        NOW,
        "a".repeat(64),
        BidNoticeResultExecutionKey(1, classificationNo, "000"),
        3,
        "낙찰사",
        "1111111111",
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
    )

    @Test
    fun `잠긴 Job과 원문 식별 정보가 다르면 쓰기 전에 영구 실패한다`() {
        val source = source(itemCount = 1).copy(requestKey = "different")
        val prepared = BidNoticeResultSourcePayloadPreparedResult(source.id, 1, page(1, 0), NOW)
        `when`(jobPort.findClaimForUpdate(1, claim().processingToken)).thenReturn(claim())
        `when`(sourcePort.findForUpdate(source.id)).thenReturn(source)

        assertThat(assertThrows<NaraSourcePayloadJobPermanentException> { finalizer.finalize(claim(), prepared) }.message)
            .contains("일치하지 않습니다")
        verifyNoInteractions(evidencePort, projectionPort, discoveryPort, wholeSetPort)
    }

    @Test
    fun `terminal failure handler는 Job 실패 정보를 페이지 증거 port로 전달한다`() {
        val handler = BidNoticeResultSourcePayloadJobTerminalFailureHandler(evidencePort)
        val context =
            NaraSourcePayloadJobTerminalFailureContext(
                1,
                NaraSourcePayloadType.BID_RESULT,
                "request-key",
                10,
                NaraCollectionRunOperation.BID_RESULT,
                "E500",
                "failed",
                NOW,
            )

        handler.handle(context)

        assertThat(handler.payloadType).isEqualTo(NaraSourcePayloadType.BID_RESULT)
        verify(evidencePort).recordTerminalFailure(BidNoticeResultTerminalFailureCommand(1, "E500", "failed", NOW))
    }

    private fun stubLocked(
        source: BidNoticeResultSourcePayloadRecord,
        target: BidNoticeResultLockedTarget,
        page: BidNoticeResultPagePreparationResult.Page,
        resolved: BidNoticeResultResolvedPage,
        itemCount: Int,
    ) {
        val claim = claim(itemCount)
        `when`(jobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        `when`(sourcePort.findForUpdate(source.id)).thenReturn(source)
        `when`(contextPort.findTargetForUpdate(target.id)).thenReturn(target)
        `when`(commandMapper.noticeKeys(page)).thenReturn(emptySet())
        `when`(contextPort.findActiveNoticesForUpdate(emptySet())).thenReturn(emptyMap())
        `when`(commandMapper.map(source, page, target, emptyMap(), NOW)).thenReturn(resolved)
    }

    private fun directSource(
        operation: BidNoticeResultSourceOperation,
        itemCount: Int,
    ) = BidNoticeResultSourcePayloadRecord(
        99,
        1,
        "request-key",
        operation,
        BidNoticeResultRequestScope.BID_NOTICE,
        BidType.CONSTRUCTION,
        json.readTree("""{"numOfRows":100}"""),
        json.readTree("""{"response":{}}"""),
        NOW.minusHours(1),
        10,
        1,
        50,
        1,
        itemCount,
    )

    private fun lockedTarget(
        operation: BidNoticeResultSourceOperation,
        resultId: Long?,
    ) = BidNoticeResultLockedTarget(
        50,
        10,
        BidNoticeResultTargetStage.DETAIL,
        operation,
        5,
        "NOTICE",
        "000",
        resultId,
        resultId?.let { "1" },
        resultId?.let { "001" },
        BidType.CONSTRUCTION,
        "direct-key",
        1,
        "PENDING",
    )

    private fun directPage(
        operation: BidNoticeResultSourceOperation,
        status: NaraBidResultEnvelopeStatus,
        classification: String? = null,
        rebid: String? = null,
    ) = BidNoticeResultPagePreparationResult.Page(
        99,
        operation,
        BidNoticeResultRequestedTargetKey("NOTICE", "000", classification, rebid),
        BidNoticeResultPreparedPageObservation(status, 1, 100, 0, 0, 0, 0),
        when (operation.semanticGroup) {
            kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup.PARTICIPANT ->
                BidNoticeResultPreparedItems.Participants(emptyList())
            else -> BidNoticeResultPreparedItems.FinalAwards(emptyList())
        },
        emptyList(),
    )

    private fun source(itemCount: Int) =
        BidNoticeResultSourcePayloadRecord(
            99,
            1,
            "request-key",
            OPERATION,
            BidNoticeResultRequestScope.WINDOW,
            BidType.CONSTRUCTION,
            json.readTree("""{"numOfRows":100}"""),
            json.readTree("""{"response":{}}"""),
            NOW.minusHours(1),
            10,
            1,
            null,
            null,
            itemCount,
        )

    private fun page(
        succeeded: Int,
        failed: Int,
    ) = BidNoticeResultPagePreparationResult.Page(
        99,
        OPERATION,
        null,
        BidNoticeResultPreparedPageObservation(
            NaraBidResultEnvelopeStatus.HAS_ROWS,
            1,
            100,
            succeeded + failed,
            succeeded,
            failed,
            0,
        ),
        BidNoticeResultPreparedItems.OpeningSummaries(emptyList()),
        emptyList(),
    )

    private fun openingProjection(source: BidNoticeResultSourcePayloadRecord) =
        BidNoticeResultScalarProjectionCommand.OpeningSummary(
            0,
            source.id,
            null,
            OPERATION,
            source.fetchedAt,
            NOW,
            "a".repeat(64),
            BidNoticeResultExecutionKey(1, "1", "001"),
            NOW.minusHours(2),
            2,
            NaraBidResultOpeningProgress.OPENED,
            "정상",
        )

    private fun claim(itemCount: Int = 1) =
        NaraSourcePayloadJobClaimResult(
            1,
            NaraSourcePayloadType.BID_RESULT,
            "request-key",
            UUID.fromString("00000000-0000-0000-0000-000000000001"),
            NaraSourcePayloadJobStatus.PROCESSING,
            1,
            OffsetDateTime.parse("2026-08-12T00:00:00Z"),
            itemCount,
            10,
            NaraCollectionRunOperation.BID_RESULT,
            1,
        )

    private companion object {
        val NOW = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        val OPERATION = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK
        val FP = "f".repeat(64)
    }
}
