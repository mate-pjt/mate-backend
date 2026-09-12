package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPrepareCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetPhase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessUseCase
import kr.co.mate.mate_api.application.service.bid.baseamount.job.BidNoticeBaseAmountSourcePayloadJobFinalizer
import kr.co.mate.mate_api.application.service.bid.baseamount.job.BidNoticeBaseAmountSourcePayloadJobHandler
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import java.time.ZoneOffset
import java.util.UUID

class NaraRangeInitialTargetIntegrationTest : NaraRangeBoundJobIntegrationSupport() {
    @Autowired private lateinit var initial: NaraRangeInitialTargetUseCase

    @Autowired private lateinit var operations: NaraRangeOperationUseCase

    @Autowired private lateinit var readiness: NaraCollectionRunOperationReadinessUseCase

    @Autowired private lateinit var baseIngest: BidNoticeBaseAmountSourcePayloadIngestionUseCase

    @Autowired private lateinit var baseHandler: BidNoticeBaseAmountSourcePayloadJobHandler

    @Autowired private lateinit var baseFinalizer: BidNoticeBaseAmountSourcePayloadJobFinalizer

    @Test
    fun `actual bound BASE empty worker records observation but cannot disguise unknown A as exclusion`() {
        val attempt = details()
        completeList(attempt, noticePayload())
        val raw = baseCommand(attempt)
        // owner가 없는 기존 자동 입력에는 실제 due가 필수다. INITIAL로 위장한 요청은 이 경계에서 먼저 거절된다.
        assertThat(assertThrows<MateException> { baseIngest.ingest(raw.copy(rangeOwnership = null)) }.errorCode)
            .isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(count("bid_notice_base_amount_source_payloads")).isZero()
        baseIngest.ingest(raw)
        val job =
            jdbc.queryForObject(
                "SELECT id FROM nara_source_payload_processing_jobs WHERE request_key=?",
                Long::class.java,
                raw.requestKey,
            )!!
        val worker = claimService.claim(job)!!
        assertThat(worker.rangeOwnership).isEqualTo(raw.rangeOwnership)
        assertThat(baseFinalizer.finalize(worker, baseHandler.prepare(worker))).isTrue()
        assertThat(jobState(job)["status"]).isEqualTo("PROCESSED")
        val observed =
            query
                .find(NaraRangeDetailQuery(attempt.requestId))
                .targets.items
                .single()
                .operations!!
        assertThat(observed.map { it.operation }).containsExactlyInAnyOrder(
            NaraCollectionRunOperation.BID_NOTICE_LIST,
            NaraCollectionRunOperation.LICENSE_LIMIT,
            NaraCollectionRunOperation.PARTICIPATION_REGION,
            NaraCollectionRunOperation.BASE_AMOUNT,
            NaraCollectionRunOperation.BID_RESULT,
        )
        val base = observed.single { it.operation == NaraCollectionRunOperation.BASE_AMOUNT }
        assertThat(base.sourcePayloadCount).isEqualTo(1)
        assertThat(base.processedPayloadCount).isEqualTo(1)
        assertThat(base.itemCount).isZero()
        assertThat(base.failedItemCount).isZero()
        val list = observed.single { it.operation == NaraCollectionRunOperation.BID_NOTICE_LIST }
        assertThat(list.status).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(list.itemCount).isEqualTo(1)
        val a = initial.create(initialCommand(attempt, NaraRangeInitialTargetPhase.A_VALUE))
        assertThat(a.selectedTargetCount).isZero()
        assertThat(a.blockedNoticeCount).isEqualTo(1)
        assertThat(
            assertThrows<MateException> {
                operations.complete(identity(attempt, NaraCollectionRunOperation.BASE_AMOUNT))
            }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
    }

    @Test
    fun `expired bound BASE finalizer cannot commit typed normalization or job completion`() {
        val attempt = details()
        completeList(attempt, noticePayload())
        val raw = baseCommand(attempt)
        baseIngest.ingest(raw)
        val job =
            jdbc.queryForObject(
                "SELECT id FROM nara_source_payload_processing_jobs WHERE request_key=?",
                Long::class.java,
                raw.requestKey,
            )!!
        val worker = claimService.claim(job)!!
        val prepared = baseHandler.prepare(worker)
        val before = jobState(job)
        val amountsBefore = jdbc.queryForList("SELECT * FROM bid_notice_base_amounts")
        clock.current.set(now.plusSeconds(181))
        assertFenced { baseFinalizer.finalize(worker, prepared) }
        assertThat(jobState(job)).isEqualTo(before)
        assertThat(jdbc.queryForList("SELECT * FROM bid_notice_base_amounts")).isEqualTo(amountsBefore)
    }

    private fun baseCommand(attempt: NaraRangeAttemptResult): BidNoticeBaseAmountSourcePayloadIngestCommand {
        val target = initial.create(initialCommand(attempt, NaraRangeInitialTargetPhase.BASE_AMOUNT)).targets.single()
        return BidNoticeBaseAmountSourcePayloadIngestCommand(
            requestKey = target.requestKey,
            collectionRunId = attempt.runId!!,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
            pageNo = null,
            targetBidNoticeId = target.bidNoticeId,
            requestedBidNtceNo = target.bidNoticeNo,
            requestedBidNtceOrd = target.bidNoticeOrder,
            requestParams = json.readTree("{}"),
            fetchedAt = now.atOffset(ZoneOffset.UTC),
            payloadJson =
                json.readTree(
                    """{"response":{"header":{"resultCode":"03"},"body":{"pageNo":1,"numOfRows":100,"totalCount":0,"items":[]}}}""",
                ),
            rangeOwnership = identity(attempt, NaraCollectionRunOperation.BASE_AMOUNT).ownership,
        )
    }

    @Test
    fun `actual frozen notices create immutable initial targets without fabricating recheck due`() {
        val attempt = details()
        completeList(attempt, noticePayload())
        val command = initialCommand(attempt, NaraRangeInitialTargetPhase.BASE_AMOUNT)
        val selected = initial.create(command)
        assertThat(selected.selectedTargetCount).isEqualTo(1)
        assertThat(selected.blockedNoticeCount).isZero()
        assertThat(selected.targets.single().bidNoticeNo).isEqualTo(noticeNumber)
        val row = jdbc.queryForMap("SELECT * FROM bid_notice_base_amount_collection_run_targets")
        assertThat(row["selection_origin"]).isEqualTo("INITIAL")
        assertThat(row["selected_next_check_at"]).isNull()
        assertThat(row["request_key"]).isEqualTo(selected.targets.single().requestKey)
        val again = initial.create(command)
        assertThat(again.copy(duplicate = false)).isEqualTo(selected)
        assertThat(again.duplicate).isTrue()
        assertThat(count("bid_notice_base_amount_collection_run_targets")).isEqualTo(1)
        assertThat(
            assertThrows<MateException> {
                initial.create(initialCommand(attempt, NaraRangeInitialTargetPhase.A_VALUE))
            }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        assertThat(count("nara_range_initial_target_snapshots")).isEqualTo(1)

        val summary = initial.create(initialCommand(attempt, NaraRangeInitialTargetPhase.BID_RESULT_SUMMARY))
        assertThat(summary.selectedTargetCount).isEqualTo(1)
        val result = jdbc.queryForMap("SELECT * FROM bid_notice_result_collection_targets")
        assertThat(result["summary_selection_origin"]).isEqualTo("INITIAL")
        assertThat(result["selected_next_check_at"]).isNull()
        assertThat(result["recheck_phase"]).isNull()
        assertThat(result["direct_request_key"]).isEqualTo(summary.targets.single().requestKey)
    }

    @Test
    fun `empty list requires both explicit zero selections before BASE can complete`() {
        val attempt = details()
        completeList(attempt, """{"response":{"header":{"resultCode":"03"}}}""")
        val operation = identity(attempt, NaraCollectionRunOperation.BASE_AMOUNT)
        assertThrows<MateException> { operations.complete(operation) }
        assertThat(
            readiness
                .getReadiness(NaraCollectionRunOperationReadinessQuery(attempt.runId!!, operation.operation))
                .targetSummary,
        ).isNull()
        initial.create(initialCommand(attempt, NaraRangeInitialTargetPhase.BASE_AMOUNT))
        assertThrows<MateException> { operations.complete(operation) }
        val a = initial.create(initialCommand(attempt, NaraRangeInitialTargetPhase.A_VALUE))
        assertThat(a.selectedTargetCount).isZero()
        assertThat(a.blockedNoticeCount).isZero()
        val ready = readiness.getReadiness(NaraCollectionRunOperationReadinessQuery(attempt.runId!!, operation.operation))
        assertThat(ready.targetSummary).isNotNull()
        assertThat(ready.targetSummary!!.selectedTargetCount).isZero()
        assertThat(ready.targetSummary!!.missingTargetCount).isZero()
        val completed = operations.complete(operation)
        assertThat(completed.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(completed.failedCount).isZero()
        assertThat(count("bid_notice_base_amount_collection_run_targets")).isZero()
    }

    @Test
    fun `initial snapshot requires current owner even for duplicate selection`() {
        val attempt = details()
        completeList(attempt, noticePayload())
        val command = initialCommand(attempt, NaraRangeInitialTargetPhase.BASE_AMOUNT)
        initial.create(command)
        val before = jdbc.queryForList("SELECT * FROM nara_range_initial_target_snapshots")
        val foreign =
            command.copy(
                identity =
                    command.identity.copy(
                        ownership = command.identity.ownership.copy(claimKey = UUID.randomUUID()),
                    ),
            )
        assertFenced { initial.create(foreign) }
        clock.current.set(now.plusSeconds(181))
        assertFenced { initial.create(command) }
        assertThat(jdbc.queryForList("SELECT * FROM nara_range_initial_target_snapshots")).isEqualTo(before)
    }

    private fun details(): NaraRangeAttemptResult {
        val selection =
            NaraRangeSelection(
                now.minusSeconds(3600),
                now.minusSeconds(1800),
                setOf(group),
                NaraRangeCollectionProfile.LIST_WITH_DETAILS,
            )
        val plan = preview.preview(NaraRangePreviewCommand(selection, NaraRangeRequestMode.FORCE, 100))
        val request =
            create.create(
                NaraRangeCreateCommand(
                    UUID.randomUUID().toString(),
                    selection,
                    NaraRangeRequestMode.FORCE,
                    100,
                    "상세 최초 수집 검증",
                    true,
                    NaraRangePreviewConfirmation(plan.previewedAt, plan.plan.stateFingerprint),
                    "initial-test",
                ),
            )
        val target =
            query
                .find(NaraRangeDetailQuery(request.requestId))
                .targets.items
                .single()
        val prepared = prepare.prepare(NaraRangeAttemptPrepareCommand(target.targetId))
        return claim.claim(
            NaraRangeAttemptClaimCommand(
                prepared.requestId,
                prepared.targetId,
                prepared.attemptId,
                prepared.dagRunId,
                UUID.randomUUID(),
            ),
        )
    }

    private fun completeList(
        attempt: NaraRangeAttemptResult,
        payload: String,
    ) {
        val job = accept(attempt, payload)
        val worker = claimService.claim(job)!!
        assertThat(finalizer.finalize(worker, handler.prepare(worker))).isTrue()
        assertThat(operations.complete(identity(attempt, NaraCollectionRunOperation.BID_NOTICE_LIST)).operationStatus)
            .isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
    }

    private fun initialCommand(
        attempt: NaraRangeAttemptResult,
        phase: NaraRangeInitialTargetPhase,
    ) = NaraRangeInitialTargetCommand(
        identity(
            attempt,
            if (phase == NaraRangeInitialTargetPhase.BID_RESULT_SUMMARY) {
                NaraCollectionRunOperation.BID_RESULT
            } else {
                NaraCollectionRunOperation.BASE_AMOUNT
            },
        ),
        phase,
    )

    private fun identity(
        attempt: NaraRangeAttemptResult,
        operation: NaraCollectionRunOperation,
    ) = NaraRangeOperationCommand(
        attempt.requestId,
        attempt.targetId,
        NaraRangeWriteOwnership(attempt.attemptId, attempt.runId!!, attempt.claim!!.claimKey, attempt.claim!!.generation),
        operation,
    )
}
