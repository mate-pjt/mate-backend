package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountNormalizationUseCase
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.adminaudit.toAdminAuditContext
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountBusinessTypePolicy
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountTechnicalFailureService
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureContext
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureHandlerRegistry
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobWriteGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTargetObservation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 기초금액·A값 결과와 원문 처리 상태를 짧은 하나의 데이터베이스 작업으로 확정한다. */
@Service
class BidNoticeBaseAmountSourcePayloadJobFinalizer(
    private val normalizationUseCase: BidNoticeBaseAmountNormalizationUseCase,
    private val manualCollectionPort: BidNoticeBaseAmountManualCollectionPort,
    private val operationPublicationCoordinator: NaraCollectionRunOperationPublicationCoordinator,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val terminalFailureHandlerRegistry: NaraSourcePayloadJobTerminalFailureHandlerRegistry,
    private val technicalFailureService: BidNoticeBaseAmountTechnicalFailureService,
    private val businessTypePolicy: BidNoticeBaseAmountBusinessTypePolicy,
    private val auditRecorder: AdminAuditEventRecorder,
    private val writeGuard: NaraSourcePayloadJobWriteGuard,
) {
    /**
     * 다른 처리와 겹치지 않게 확보한 원문 작업, 준비된 결과, 수동 요청의 업무 유형을 다시 확인한 뒤 한 번에 저장한다.
     *
     * 수동 요청이면 원문 작업과 요청을 최종 상태로 저장한 뒤 같은 기록을 이용해 수집 작업과 사용자 공개 여부도 함께 확정한다.
     *
     * @param claim 앞선 단계에서 확보한 원문 작업 ID와 이 작업을 처리할 권한값
     * @param preparedResult 데이터베이스 저장 전에 정리한 입력값 또는 여러 건 처리 중 발생한 실패 정보
     * @return 현재 처리 권한으로 원문 작업을 확보해 최종 결과를 저장했으면 `true`, 이미 다른 처리가 끝냈으면 `false`
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: BidNoticeBaseAmountSourcePayloadPreparedResult,
    ): Boolean {
        val guard = writeGuard.beginOwned(claim) ?: return false
        val actual = processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken) ?: return false
        val lockedClaim = writeGuard.verifyLockedClaim(guard, actual, claim.processingToken)
        writeGuard.verifyDetailPrepared(
            guard,
            preparedResult.payloadType,
            (preparedResult as? BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize)?.command?.sourcePayloadId,
        )
        val manual = manualCollectionPort.findByProcessingJobIdForUpdate(claim.jobId)
        val lockedBusinessType = lockedClaim.businessType ?: permanentError("기초금액 Job 업무 유형이 없습니다.")
        businessTypePolicy.requireSame(lockedBusinessType, preparedResult.businessType, "잠근 Job과 준비 결과")
        manual?.let { businessTypePolicy.requireSame(it.businessType, lockedBusinessType, "수동 수집 요청과 잠근 Job") }
        if (manual != null && manual.collectionRunId != lockedClaim.collectionRunId) {
            permanentError("수동 수집 요청과 Job의 Collection Run이 일치하지 않습니다. jobId=${claim.jobId}")
        }
        var manualCompletionStatus: BidNoticeBaseAmountManualCollectionStatus? = null
        val completion =
            when (preparedResult) {
                is BidNoticeBaseAmountSourcePayloadPreparedResult.BatchFailure -> {
                    handleTerminalFailure(
                        claim = lockedClaim,
                        errorCode = BATCH_FAILURE_CODE,
                        errorMessage = preparedResult.errorMessage,
                        failedAt = preparedResult.processedAt,
                    )
                    NaraSourcePayloadJobCompleteCommand(
                        jobId = claim.jobId,
                        processingToken = claim.processingToken,
                        status = NaraSourcePayloadJobStatus.FAILED,
                        itemCount = preparedResult.itemCount,
                        succeededItemCount = 0,
                        failedItemCount = preparedResult.itemCount,
                        excludedItemCount = 0,
                        completedAt = preparedResult.processedAt,
                        errorMessage = preparedResult.errorMessage,
                    )
                }

                is BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize -> {
                    val normalized = normalizationUseCase.normalize(preparedResult.command)
                    validateCounts(
                        normalized.itemCount,
                        normalized.succeededItemCount,
                        normalized.failedItemCount,
                        normalized.excludedItemCount,
                    )
                    when (normalized.targetObservation) {
                        BidNoticeBaseAmountTargetObservation.SUCCESS,
                        -> {
                            val bidNoticeId =
                                preparedResult.command.targetBidNoticeId
                                    ?: permanentError("단건 재확인 성공 결과에 대상 공고 ID가 없습니다.")
                            technicalFailureService.reset(
                                bidNoticeId = bidNoticeId,
                                targetType = preparedResult.command.sourceOperation.toTargetType(),
                            )
                            manualCompletionStatus = BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED
                        }

                        BidNoticeBaseAmountTargetObservation.NO_DATA -> {
                            val bidNoticeId =
                                preparedResult.command.targetBidNoticeId
                                    ?: permanentError("단건 재확인 정상 0건 결과에 대상 공고 ID가 없습니다.")
                            technicalFailureService.reset(
                                bidNoticeId = bidNoticeId,
                                targetType = preparedResult.command.sourceOperation.toTargetType(),
                            )
                            manualCompletionStatus = BidNoticeBaseAmountManualCollectionStatus.NO_DATA
                        }

                        BidNoticeBaseAmountTargetObservation.FAILURE ->
                            handleTerminalFailure(
                                claim = lockedClaim,
                                errorCode = TARGET_FAILURE_CODE,
                                errorMessage =
                                    "단건 재확인 대상 공고를 정상 처리하지 못했습니다. " +
                                        "failedItemCount=${normalized.failedItemCount}",
                                failedAt = preparedResult.command.normalizedAt,
                            )

                        BidNoticeBaseAmountTargetObservation.NOT_APPLICABLE -> Unit
                    }
                    NaraSourcePayloadJobCompleteCommand(
                        jobId = claim.jobId,
                        processingToken = claim.processingToken,
                        status = completedStatus(normalized.succeededItemCount, normalized.failedItemCount),
                        itemCount = normalized.itemCount,
                        succeededItemCount = normalized.succeededItemCount,
                        failedItemCount = normalized.failedItemCount,
                        excludedItemCount = normalized.excludedItemCount,
                        completedAt = preparedResult.command.normalizedAt,
                    )
                }
            }
        check(processingJobPort.complete(completion)) {
            "잠근 기초금액 원문 처리 Job을 완료 상태로 저장할 수 없습니다. jobId=${claim.jobId}"
        }
        manualCompletionStatus?.let { status ->
            manual?.let { completeManualCollection(lockedClaim, it, status, completion.completedAt) }
        }
        writeGuard.finish(guard)
        return true
    }

    /** 수동 요청과 원문 작업을 최종 상태로 저장한 뒤 한 작업 단위에서 수집 작업 종료와 공개 여부 판단을 반영한다. */
    private fun completeManualCollection(
        claim: NaraSourcePayloadJobClaimResult,
        manual: BidNoticeBaseAmountManualCollectionRecord,
        status: BidNoticeBaseAmountManualCollectionStatus,
        completedAt: OffsetDateTime,
    ) {
        check(
            manualCollectionPort.complete(
                BidNoticeBaseAmountManualCollectionCompleteCommand(
                    requestId = manual.requestId,
                    processingJobId = claim.jobId,
                    status = status,
                    completedAt = completedAt,
                ),
            ),
        ) {
            "수동 수집 요청을 완료 상태로 저장할 수 없습니다. requestId=${manual.requestId}, jobId=${claim.jobId}"
        }
        // 수동 요청과 원문 작업의 최종 상태를 저장한 뒤 같은 기록을 다시 읽어 수집 작업 종료와 공개 여부를 함께 확정한다.
        operationPublicationCoordinator.completeAndProject(
            NaraCollectionRunOperationCompleteSaveCommand(
                collectionRunId = manual.collectionRunId,
                operation = NaraCollectionRunOperation.BASE_AMOUNT,
                completedAt = completedAt,
            ),
        )
        auditRecorder.recordTerminal(manual.toAdminAuditContext(), AdminAuditResult.COMPLETED, null, completedAt)
    }

    private fun handleTerminalFailure(
        claim: NaraSourcePayloadJobClaimResult,
        errorCode: String,
        errorMessage: String,
        failedAt: OffsetDateTime,
    ) {
        terminalFailureHandlerRegistry.handleIfPresent(
            NaraSourcePayloadJobTerminalFailureContext(
                jobId = claim.jobId,
                payloadType = claim.payloadType,
                requestKey = claim.requestKey,
                collectionRunId = claim.collectionRunId,
                collectionOperation = claim.collectionOperation,
                errorCode = errorCode,
                errorMessage = errorMessage,
                failedAt = failedAt,
            ),
        )
    }

    private fun validateCounts(
        itemCount: Int,
        succeededItemCount: Int,
        failedItemCount: Int,
        excludedItemCount: Int,
    ) {
        if (itemCount != succeededItemCount + failedItemCount + excludedItemCount) {
            throw NaraSourcePayloadJobPermanentException(
                "기초금액 처리 건수 합계가 원문과 일치하지 않습니다. " +
                    "itemCount=$itemCount, succeeded=$succeededItemCount, failed=$failedItemCount, excluded=$excludedItemCount",
            )
        }
    }

    private fun completedStatus(
        succeededItemCount: Int,
        failedItemCount: Int,
    ): NaraSourcePayloadJobStatus =
        when {
            failedItemCount == 0 -> NaraSourcePayloadJobStatus.PROCESSED
            succeededItemCount == 0 -> NaraSourcePayloadJobStatus.FAILED
            else -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
        }

    private fun BidNoticeBaseAmountSourceOperation.toTargetType(): BidNoticeBaseAmountCollectionTargetType =
        when (this) {
            BidNoticeBaseAmountSourceOperation.BASE_AMOUNT ->
                BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT

            BidNoticeBaseAmountSourceOperation.A_VALUE ->
                BidNoticeBaseAmountCollectionTargetType.A_VALUE
        }

    private fun permanentError(message: String): Nothing = throw NaraSourcePayloadJobPermanentException(message)

    private companion object {
        private const val BATCH_FAILURE_CODE = "BASE_AMOUNT_BATCH_FAILURE"
        private const val TARGET_FAILURE_CODE = "BASE_AMOUNT_TARGET_FAILURE"
    }
}
