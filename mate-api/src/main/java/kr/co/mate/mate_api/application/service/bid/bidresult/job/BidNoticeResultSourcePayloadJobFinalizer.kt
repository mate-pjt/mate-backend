package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFinalizationContextPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOtherWinnerPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPageEvidencePort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultProjectionPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSummaryDiscoveryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultWholeSetPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarNoRowsCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarProjectionCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultTerminalFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultWholeSetFinalizeCommand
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
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetBinding
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeStatus
import kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeResultAlertEventRecordingService
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureContext
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureHandler
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobWriteGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 수집한 결과 원문을 저장하고, 처음 공개된 결과의 알림 사건까지 한 트랜잭션에서 확정한다. */
@Service
class BidNoticeResultSourcePayloadJobFinalizer(
    private val jobPort: NaraSourcePayloadProcessingJobPort,
    private val sourcePort: BidNoticeResultSourcePayloadPort,
    private val contextPort: BidNoticeResultFinalizationContextPort,
    private val evidencePort: BidNoticeResultPageEvidencePort,
    private val projectionPort: BidNoticeResultProjectionPort,
    private val otherWinnerPort: BidNoticeResultOtherWinnerPort,
    private val discoveryPort: BidNoticeResultSummaryDiscoveryPort,
    private val wholeSetPort: BidNoticeResultWholeSetPort,
    private val alertEventRecordingService: BidNoticeResultAlertEventRecordingService,
    private val commandMapper: BidNoticeResultPersistenceCommandMapper,
    private val fingerprint: BidNoticeResultContentFingerprint,
    private val writeGuard: NaraSourcePayloadJobWriteGuard,
) {
    /**
     * 잠근 수집 작업과 해석된 결과를 받아 원문 적용, 작업 완료, 개찰 결과 사건 기록을 함께 처리한다.
     *
     * @param claim 처리 권한을 확인할 작업 ID와 처리 토큰
     * @param prepared 원문 ID, 해석된 결과, 실제 반영 시각
     * @return 처리 토큰이 여전히 유효해 저장을 마쳤으면 `true`, 이미 다른 처리가 끝냈으면 `false`
     * @throws NaraSourcePayloadJobPermanentException 원문 대상이나 결과 내용이 서로 모순될 때
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        prepared: BidNoticeResultSourcePayloadPreparedResult,
    ): Boolean {
        val guard = writeGuard.beginOwned(claim) ?: return false
        val actual = jobPort.findClaimForUpdate(claim.jobId, claim.processingToken) ?: return false
        val lockedClaim = writeGuard.verifyLockedClaim(guard, actual, claim.processingToken)
        writeGuard.verifyDetailPrepared(guard, prepared.payloadType, prepared.sourcePayloadId)
        val source = sourcePort.findForUpdate(prepared.sourcePayloadId) ?: permanent("BID_RESULT 원문을 잠글 수 없습니다.")
        validateLockedContext(lockedClaim, source, prepared)
        val target =
            source.collectionTargetId?.let { targetId ->
                contextPort.findTargetForUpdate(targetId) ?: permanent("BID_RESULT direct target을 잠글 수 없습니다.")
            }
        validateTarget(source, prepared.page, target)

        val parents = contextPort.findActiveNoticesForUpdate(commandMapper.noticeKeys(prepared.page))
        val resolved = commandMapper.map(source, prepared.page, target, parents, prepared.processedAt)
        evidencePort.save(resolved.evidence)
        val completedResultIds = linkedSetOf<Long>()
        resolved.scalarProjections.forEach { projection ->
            val outcome = projectionPort.apply(projection)
            completedResultIds += outcome.completedResultIds
            if (
                projection is BidNoticeResultScalarProjectionCommand.FinalAward &&
                outcome.decision == BidNoticeResultProjectionApplyResult.APPLIED
            ) {
                otherWinnerPort.replace(projection.resultKey, resolved.otherWinners[projection].orEmpty(), prepared.processedAt)
            }
            if (projection is BidNoticeResultScalarProjectionCommand.OpeningSummary) {
                discoveryPort.record(projection)
            }
        }
        val scalarNoRowsResult = applyScalarNoRows(source, prepared, target)
        validateCounts(prepared, resolved)

        val status = resolveJobStatus(resolved.succeededItemCount, resolved.failedItemCount)
        check(
            jobPort.complete(
                NaraSourcePayloadJobCompleteCommand(
                    jobId = lockedClaim.jobId,
                    processingToken = lockedClaim.processingToken,
                    status = status,
                    itemCount = prepared.sourceItemCount,
                    succeededItemCount = resolved.succeededItemCount,
                    failedItemCount = resolved.failedItemCount,
                    excludedItemCount = resolved.excludedItemCount,
                    completedAt = prepared.processedAt,
                ),
            ),
        ) { "잠근 BID_RESULT Job을 완료할 수 없습니다. jobId=${lockedClaim.jobId}" }

        val wholeSetResult =
            target?.let { lockedTarget ->
                wholeSetPort.finalizeIfReady(
                    BidNoticeResultWholeSetFinalizeCommand(lockedTarget.id, source.sourceOperation, prepared.processedAt),
                )
            }
        wholeSetResult?.let { result ->
            handleWholeSetResult(source, result.decision)
            completedResultIds += result.completedResultIds
        }
        if (completedResultIds.isNotEmpty()) {
            alertEventRecordingService.recordCompletedResults(completedResultIds, prepared.processedAt)
        }
        markTargetNoDataIfConfirmed(source, prepared, target, scalarNoRowsResult, wholeSetResult)
        writeGuard.finish(guard)
        return true
    }

    private fun resolveJobStatus(
        succeededItemCount: Int,
        failedItemCount: Int,
    ): NaraSourcePayloadJobStatus =
        when {
            failedItemCount == 0 -> NaraSourcePayloadJobStatus.PROCESSED
            succeededItemCount > 0 -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
            else -> NaraSourcePayloadJobStatus.FAILED
        }

    private fun applyScalarNoRows(
        source: BidNoticeResultSourcePayloadRecord,
        prepared: BidNoticeResultSourcePayloadPreparedResult,
        target: BidNoticeResultLockedTarget?,
    ): BidNoticeResultProjectionOutcome? {
        if (
            prepared.page.observation.envelopeStatus != NaraBidResultEnvelopeStatus.NO_ROWS ||
            source.sourceOperation.semanticGroup in WHOLE_SET_GROUPS
        ) {
            return null
        }
        val lockedTarget = target ?: return null
        val resultIds =
            lockedTarget.bidResultId?.let(::listOf)
                ?: contextPort.findTargetResultIdsForUpdate(lockedTarget.id)
        return projectionPort.applyNoRows(
            BidNoticeResultScalarNoRowsCommand(
                sourcePayloadId = source.id,
                targetId = lockedTarget.id,
                sourceOperation = source.sourceOperation,
                sourceVersionAt = source.fetchedAt,
                observedAt = prepared.processedAt,
                contentFingerprint =
                    fingerprint.create(
                        listOf("SCALAR_NO_ROWS", source.sourceOperation, lockedTarget.id, resultIds.sorted()),
                    ),
                bidResultIds = resultIds,
            ),
        )
    }

    private fun markTargetNoDataIfConfirmed(
        source: BidNoticeResultSourcePayloadRecord,
        prepared: BidNoticeResultSourcePayloadPreparedResult,
        target: BidNoticeResultLockedTarget?,
        scalarResult: BidNoticeResultProjectionOutcome?,
        wholeSetResult: BidNoticeResultWholeSetOutcome?,
    ) {
        if (prepared.page.observation.envelopeStatus != NaraBidResultEnvelopeStatus.NO_ROWS || target == null) return
        if (source.pageNo != 1 || source.targetPageCount != 1 || target.expectedPayloadCount != 1) {
            permanent("정상 0건 BID_RESULT direct target의 page 계약이 1 page가 아닙니다.")
        }
        val accepted =
            when (source.sourceOperation.semanticGroup) {
                in WHOLE_SET_GROUPS ->
                    wholeSetResult?.decision == BidNoticeResultWholeSetFinalizeResult.APPLIED ||
                        wholeSetResult?.decision == BidNoticeResultWholeSetFinalizeResult.DUPLICATE ||
                        wholeSetResult?.decision == BidNoticeResultWholeSetFinalizeResult.SUPERSEDED
                else ->
                    scalarResult?.decision == BidNoticeResultProjectionApplyResult.APPLIED ||
                        scalarResult?.decision == BidNoticeResultProjectionApplyResult.DUPLICATE ||
                        scalarResult?.decision == BidNoticeResultProjectionApplyResult.SUPERSEDED
            }
        if (accepted && !contextPort.markTargetNoData(target.id, prepared.processedAt)) {
            permanent("정상 0건 BID_RESULT target을 NO_DATA로 전이할 수 없습니다.")
        }
    }

    private fun handleWholeSetResult(
        source: BidNoticeResultSourcePayloadRecord,
        result: BidNoticeResultWholeSetFinalizeResult,
    ) {
        when (result) {
            BidNoticeResultWholeSetFinalizeResult.CONTRACT_CONFLICT ->
                permanent("BID_RESULT whole-set 증거가 완결성 계약을 충족하지 못했습니다. operation=${source.sourceOperation}")

            BidNoticeResultWholeSetFinalizeResult.BLOCKED_BY_PAGE_FAILURE -> Unit

            BidNoticeResultWholeSetFinalizeResult.NOT_APPLICABLE ->
                if (source.sourceOperation.semanticGroup in WHOLE_SET_GROUPS) {
                    permanent("whole-set operation이 적용 불가능 상태로 반환됐습니다. operation=${source.sourceOperation}")
                }

            BidNoticeResultWholeSetFinalizeResult.WAITING,
            BidNoticeResultWholeSetFinalizeResult.APPLIED,
            BidNoticeResultWholeSetFinalizeResult.DUPLICATE,
            BidNoticeResultWholeSetFinalizeResult.SUPERSEDED,
            -> Unit
        }
    }

    private fun validateLockedContext(
        claim: NaraSourcePayloadJobClaimResult,
        source: BidNoticeResultSourcePayloadRecord,
        prepared: BidNoticeResultSourcePayloadPreparedResult,
    ) {
        if (
            claim.payloadType != NaraSourcePayloadType.BID_RESULT ||
            source.processingJobId != claim.jobId ||
            source.requestKey != claim.requestKey ||
            source.collectionRunId != claim.collectionRunId ||
            claim.collectionOperation != NaraCollectionRunOperation.BID_RESULT ||
            source.pageNo != claim.pageNo ||
            source.itemCount != claim.itemCount ||
            prepared.page.sourcePayloadId != source.id ||
            prepared.page.sourceOperation != source.sourceOperation
        ) {
            permanent("BID_RESULT finalizer의 Job, 원문, 준비 결과가 일치하지 않습니다. jobId=${claim.jobId}")
        }
    }

    private fun validateTarget(
        source: BidNoticeResultSourcePayloadRecord,
        page: BidNoticeResultPagePreparationResult.Page,
        target: BidNoticeResultLockedTarget?,
    ) {
        if (source.requestScope == BidNoticeResultRequestScope.WINDOW) {
            if (target != null || page.requestedTargetKey != null) permanent("WINDOW BID_RESULT에 direct target 정보가 있습니다.")
            return
        }
        val locked = target ?: permanent("BID_NOTICE BID_RESULT에 direct target이 없습니다.")
        val requested = page.requestedTargetKey ?: permanent("BID_NOTICE 준비 결과에 요청 target key가 없습니다.")
        if (
            locked.collectionRunId != source.collectionRunId ||
            locked.sourceOperation != source.sourceOperation ||
            locked.businessType != source.businessType ||
            locked.bidNoticeNo != requested.bidNoticeNo ||
            locked.bidNoticeOrder != requested.bidNoticeOrder
        ) {
            permanent("BID_RESULT 원문과 direct target context가 일치하지 않습니다.")
        }
        if (
            source.sourceOperation.targetBinding == BidNoticeResultTargetBinding.RESULT &&
            (locked.bidClassificationNo != requested.bidClassificationNo || locked.rebidNo != requested.rebidNo)
        ) {
            permanent("BID_RESULT result-level target key가 요청값과 일치하지 않습니다.")
        }
        if (source.targetPageCount != locked.expectedPayloadCount) {
            permanent("BID_RESULT 원문의 target page 수와 target snapshot이 일치하지 않습니다.")
        }
    }

    private fun validateCounts(
        prepared: BidNoticeResultSourcePayloadPreparedResult,
        resolved: BidNoticeResultResolvedPage,
    ) {
        if (prepared.sourceItemCount != resolved.succeededItemCount + resolved.failedItemCount + resolved.excludedItemCount) {
            permanent("BID_RESULT 처리 건수 합계가 원문 itemCount와 일치하지 않습니다.")
        }
    }

    private fun permanent(message: String): Nothing = throw NaraSourcePayloadJobPermanentException(message)

    private companion object {
        val WHOLE_SET_GROUPS = setOf(BidNoticeResultSemanticGroup.PARTICIPANT, BidNoticeResultSemanticGroup.RESERVE_PRICE)
    }
}

/** finalizer rollback 뒤 공통 실패 transaction에서 direct target의 실패 증거를 함께 기록한다. */
@Service
class BidNoticeResultSourcePayloadJobTerminalFailureHandler(
    private val evidencePort: BidNoticeResultPageEvidencePort,
) : NaraSourcePayloadJobTerminalFailureHandler {
    override val payloadType = NaraSourcePayloadType.BID_RESULT

    override fun handle(context: NaraSourcePayloadJobTerminalFailureContext) {
        evidencePort.recordTerminalFailure(
            BidNoticeResultTerminalFailureCommand(
                processingJobId = context.jobId,
                errorCode = context.errorCode,
                errorMessage = context.errorMessage,
                failedAt = context.failedAt,
            ),
        )
    }
}
